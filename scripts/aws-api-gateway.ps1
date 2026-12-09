<#
.SYNOPSIS
  Crea (o actualiza) el API Manager de ClassFlow en AWS: un API Gateway HTTP API con
  JWT Authorizer de Microsoft Entra ID delante del API Gateway Spring que corre en EC2.

.DESCRIPTION
  Frontend --(Bearer JWT de Entra)--> AWS API Gateway (valida el JWT) --> Spring Gateway EC2 --> microservicios

  - Una ruta por cada prefijo del backend (ANY /api/<x> y ANY /api/<x>/{proxy+}), todas con el
    JWT Authorizer. Una peticion sin token o con un token invalido recibe 401 en AWS y nunca
    llega al backend.
  - Una sola integracion HTTP_PROXY hacia el Spring Gateway, que conserva la ruta original
    (overwrite:path = $request.path).
  - CORS lo responde AWS (incluido el preflight OPTIONS, que no pasa por el authorizer).
  - Stage $default con auto-deploy.

  Es idempotente: si el API, el authorizer, la integracion o una ruta ya existen, los reutiliza
  y los deja alineados con los parametros.

  Requiere AWS CLI v2 con credenciales (aws configure) y permisos sobre apigateway.

.EXAMPLE
  .\scripts\aws-api-gateway.ps1 -Region us-east-1 `
      -BackendUrl http://ec2-1-2-3-4.compute-1.amazonaws.com:8080 `
      -TenantId 00000000-0000-0000-0000-000000000000 `
      -ApiAudience api://11111111-1111-1111-1111-111111111111 `
      -FrontendOrigin https://classflow.example.com
#>
param(
    [Parameter(Mandatory = $true)][string]$Region,
    # URL base del Spring Gateway en EC2, sin /api ni barra final (http://<DNS publico>:8080 o https://<dominio>).
    [Parameter(Mandatory = $true)][string]$BackendUrl,
    [Parameter(Mandatory = $true)][string]$TenantId,
    # Igual que ENTRA_API_AUDIENCE del backend. Los tokens v1 traen el Application ID URI (api://...) como aud.
    [Parameter(Mandatory = $true)][string]$ApiAudience,
    # Origen(es) del frontend para CORS, p. ej. https://classflow.example.com y http://localhost:3000
    [Parameter(Mandatory = $true)][string[]]$FrontendOrigin,
    # Issuer de los tokens. v1 (actual): https://sts.windows.net/<tenant>/ ; v2: https://login.microsoftonline.com/<tenant>/v2.0
    [ValidateSet('v1', 'v2')][string]$TokenVersion = 'v1',
    # Scope que debe traer el token (claim scp). Vacio para no exigir scope.
    [string]$RequiredScope = 'access_as_user',
    [string]$ApiName = 'classflow-api'
)

$ErrorActionPreference = 'Stop'

# Prefijos que enruta el Spring Gateway (api-gateway/src/main/resources/application-docker.yml).
$Prefixes = @(
    'bff', 'auth',
    'courses', 'subjects', 'evaluations', 'grades',
    'attendance', 'annotations',
    'messages', 'announcements', 'rabbitmq',
    'notifications',
    'analytics', 'kafka'
)

$Issuer = if ($TokenVersion -eq 'v1') { "https://sts.windows.net/$TenantId/" } else { "https://login.microsoftonline.com/$TenantId/v2.0" }
$BackendUrl = $BackendUrl.TrimEnd('/')
$TempDir = Join-Path ([System.IO.Path]::GetTempPath()) ("classflow-apigw-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $TempDir | Out-Null

function Invoke-Aws {
    $output = & aws @args --region $Region --output json
    if ($LASTEXITCODE -ne 0) { throw "Fallo: aws $($args -join ' ')" }
    if ($output) { return ($output -join "`n") | ConvertFrom-Json }
}

# Los valores JSON se pasan por archivo para evitar los problemas de comillas de PowerShell 5.1.
function New-JsonFile([string]$Name, $Value) {
    $path = Join-Path $TempDir $Name
    $json = $Value | ConvertTo-Json -Depth 5 -Compress
    [System.IO.File]::WriteAllText($path, $json, (New-Object System.Text.UTF8Encoding($false)))
    return "file://$path"
}

try {
    $cors = New-JsonFile 'cors.json' @{
        AllowOrigins  = @($FrontendOrigin)
        AllowMethods  = @('GET', 'POST', 'PUT', 'PATCH', 'DELETE', 'OPTIONS')
        AllowHeaders  = @('authorization', 'content-type')
        ExposeHeaders = @('authorization')
        MaxAge        = 3600
    }

    # 1) API HTTP
    $api = (Invoke-Aws apigatewayv2 get-apis).Items | Where-Object { $_.Name -eq $ApiName } | Select-Object -First 1
    if ($api) {
        Write-Host "API '$ApiName' ya existe ($($api.ApiId)); se actualiza CORS."
        Invoke-Aws apigatewayv2 update-api --api-id $api.ApiId --cors-configuration $cors | Out-Null
    } else {
        $api = Invoke-Aws apigatewayv2 create-api --name $ApiName --protocol-type HTTP `
            --description "API Manager de ClassFlow: valida el JWT de Entra y enruta al backend" `
            --cors-configuration $cors
        Write-Host "API '$ApiName' creada ($($api.ApiId))."
    }
    $apiId = $api.ApiId

    # 2) JWT Authorizer (Microsoft Entra ID)
    # Los tokens v1 traen como aud el Application ID URI (api://<id>) y los v2 el client ID solo;
    # se aceptan ambas formas, igual que EntraSecurityConfig del Spring Gateway.
    $clientId = $ApiAudience -replace '^api://', ''
    $audiences = @($clientId, "api://$clientId")
    $jwtConfig = New-JsonFile 'jwt.json' @{ Audience = $audiences; Issuer = $Issuer }
    $authorizer = (Invoke-Aws apigatewayv2 get-authorizers --api-id $apiId).Items |
        Where-Object { $_.Name -eq 'entra-jwt' } | Select-Object -First 1
    if ($authorizer) {
        Invoke-Aws apigatewayv2 update-authorizer --api-id $apiId --authorizer-id $authorizer.AuthorizerId `
            --jwt-configuration $jwtConfig --identity-source '$request.header.Authorization' | Out-Null
        Write-Host "Authorizer 'entra-jwt' actualizado."
    } else {
        $authorizer = Invoke-Aws apigatewayv2 create-authorizer --api-id $apiId --name entra-jwt `
            --authorizer-type JWT --identity-source '$request.header.Authorization' --jwt-configuration $jwtConfig
        Write-Host "Authorizer 'entra-jwt' creado."
    }
    $authorizerId = $authorizer.AuthorizerId

    # 3) Integracion HTTP_PROXY hacia el Spring Gateway, conservando la ruta original.
    $requestParams = New-JsonFile 'params.json' @{ 'overwrite:path' = '$request.path' }
    $integration = (Invoke-Aws apigatewayv2 get-integrations --api-id $apiId).Items |
        Where-Object { $_.IntegrationType -eq 'HTTP_PROXY' } | Select-Object -First 1
    if ($integration) {
        Invoke-Aws apigatewayv2 update-integration --api-id $apiId --integration-id $integration.IntegrationId `
            --integration-method ANY --integration-uri $BackendUrl --request-parameters $requestParams | Out-Null
        Write-Host "Integracion actualizada -> $BackendUrl"
    } else {
        $integration = Invoke-Aws apigatewayv2 create-integration --api-id $apiId --integration-type HTTP_PROXY `
            --integration-method ANY --integration-uri $BackendUrl --payload-format-version 1.0 `
            --request-parameters $requestParams
        Write-Host "Integracion creada -> $BackendUrl"
    }
    $target = "integrations/$($integration.IntegrationId)"

    # 4) Rutas: una por prefijo, todas protegidas por el authorizer.
    $existing = @{}
    (Invoke-Aws apigatewayv2 get-routes --api-id $apiId).Items | ForEach-Object { $existing[$_.RouteKey] = $_.RouteId }
    $scopeArgs = if ($RequiredScope) { @('--authorization-scopes', $RequiredScope) } else { @() }

    foreach ($prefix in $Prefixes) {
        foreach ($routeKey in @("ANY /api/$prefix", "ANY /api/$prefix/{proxy+}")) {
            $common = @('--authorization-type', 'JWT', '--authorizer-id', $authorizerId, '--target', $target) + $scopeArgs
            if ($existing.ContainsKey($routeKey)) {
                Invoke-Aws apigatewayv2 update-route --api-id $apiId --route-id $existing[$routeKey] @common | Out-Null
                Write-Host "  = $routeKey"
            } else {
                Invoke-Aws apigatewayv2 create-route --api-id $apiId --route-key $routeKey @common | Out-Null
                Write-Host "  + $routeKey"
            }
        }

        # Preflight CORS: una ruta ANY tambien atrapa OPTIONS y le aplicaria el authorizer (401), y el
        # navegador descarta un preflight que no sea 2xx. Una ruta OPTIONS del mismo path tiene prioridad
        # sobre ANY, no exige token (el navegador nunca lo envia en el preflight) y AWS agrega los
        # headers CORS configurados en el API.
        foreach ($routeKey in @("OPTIONS /api/$prefix", "OPTIONS /api/$prefix/{proxy+}")) {
            $preflight = @('--authorization-type', 'NONE', '--target', $target)
            if ($existing.ContainsKey($routeKey)) {
                Invoke-Aws apigatewayv2 update-route --api-id $apiId --route-id $existing[$routeKey] @preflight | Out-Null
                Write-Host "  = $routeKey (preflight, sin token)"
            } else {
                Invoke-Aws apigatewayv2 create-route --api-id $apiId --route-key $routeKey @preflight | Out-Null
                Write-Host "  + $routeKey (preflight, sin token)"
            }
        }
    }

    # 5) Stage $default con auto-deploy.
    $stage = (Invoke-Aws apigatewayv2 get-stages --api-id $apiId).Items | Where-Object { $_.StageName -eq '$default' }
    if (-not $stage) {
        Invoke-Aws apigatewayv2 create-stage --api-id $apiId --stage-name '$default' --auto-deploy | Out-Null
        Write-Host "Stage `$default creado (auto-deploy)."
    }

    $endpoint = (Invoke-Aws apigatewayv2 get-api --api-id $apiId).ApiEndpoint
    Write-Host ""
    Write-Host "Listo. Endpoint del API Manager: $endpoint"
    Write-Host "Frontend: compilar con VITE_API_BASE_URL=$endpoint/api"
    Write-Host "Prueba sin token (debe responder 401): curl.exe -i $endpoint/api/courses"
} finally {
    Remove-Item -Recurse -Force $TempDir -ErrorAction SilentlyContinue
}
