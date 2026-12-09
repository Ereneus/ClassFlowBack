# API Manager en la nube: AWS API Gateway + Microsoft Entra ID

El API Manager de ClassFlow es un **AWS API Gateway (HTTP API)** con un **JWT Authorizer** de
Microsoft Entra ID. Es la única puerta pública del backend: valida el access token antes de dejar
pasar la petición al API Gateway Spring que corre en EC2.

```text
Frontend React (MSAL)
   |  Authorization: Bearer <access token de Entra>
   v
AWS API Gateway  classflow-api  (https://<api-id>.execute-api.<region>.amazonaws.com)
   |  JWT Authorizer "entra-jwt": firma (JWKS de Entra), issuer, audience, expiración y scope
   |  token ausente o inválido -> 401 en AWS, no llega al backend
   v
API Gateway Spring (EC2 classflow-back :8080)  -> vuelve a validar el token (defensa en profundidad)
   v
bff · ms-auth · ms-academic · ms-assistance · ms-message · ms-notification · ms-analytics · ms-kafka-admin
```

## Qué se configura

| Elemento | Valor |
|---|---|
| API | `classflow-api`, tipo HTTP, stage `$default` con auto-deploy |
| Authorizer | `entra-jwt`, tipo JWT, fuente `$request.header.Authorization` |
| Issuer | `https://login.microsoftonline.com/<TENANT_ID>/v2.0` (`-TokenVersion v2`): la SPA recibe tokens v2. Con `issuer does not match` en `www-authenticate`, revisar `iss` del token en jwt.ms |
| Audience | `<API_CLIENT_ID>` y `api://<API_CLIENT_ID>` (v2 usa el client ID, v1 el Application ID URI) |
| Scope exigido | `access_as_user` (claim `scp` del token) |
| Integración | `HTTP_PROXY` `ANY` hacia el Spring Gateway, con `overwrite:path = $request.path` (conserva la ruta) |
| CORS | Lo responde AWS: origen del frontend, métodos `GET POST PUT PATCH DELETE OPTIONS`, headers `authorization, content-type` |

Rutas, cuatro por prefijo:

- `ANY /api/<prefijo>` y `ANY /api/<prefijo>/{proxy+}`: con el JWT Authorizer.
- `OPTIONS /api/<prefijo>` y `OPTIONS /api/<prefijo>/{proxy+}`: sin authorizer, solo para el preflight CORS.
  Sin ellas, la ruta `ANY` también atrapa el `OPTIONS`, responde 401 y el navegador bloquea la llamada
  (el preflight nunca lleva token). Una ruta con método explícito tiene prioridad sobre `ANY`.

| Microservicio | Prefijos |
|---|---|
| bff | `bff` |
| ms-auth | `auth` |
| ms-academic | `courses`, `subjects`, `evaluations`, `grades` |
| ms-assistance | `attendance`, `annotations` |
| ms-message | `messages`, `announcements`, `rabbitmq` |
| ms-notification | `notifications` |
| ms-analytics | `analytics` |
| ms-kafka-admin | `kafka` |

Son los mismos prefijos que enruta `api-gateway/src/main/resources/application-docker.yml`; si se
agrega un microservicio, hay que sumarlo en `$Prefixes` del script.

## Crear o actualizar el API Manager

Requisitos: AWS CLI v2 con credenciales (`aws configure`) y el Spring Gateway levantado en EC2.

```powershell
.\scripts\aws-api-gateway.ps1 -Region us-east-1 `
    -BackendUrl http://<DNS publico de classflow-back>:8080 `
    -TenantId <TENANT_ID> `
    -ApiAudience api://<API_CLIENT_ID> `
    -FrontendOrigin https://<dominio del frontend>, http://localhost:3000
```

El script es idempotente: se puede volver a correr para cambiar el backend, el origen CORS o el
issuer (`-TokenVersion v2` si el manifiesto de la API pasa a tokens v2). Al final imprime el
endpoint del API Manager.

**Red:** un HTTP API sin VPC Link llama al backend por Internet, así que el Security Group de
`classflow-back` debe aceptar el puerto de `-BackendUrl` (8080, o 443 si se usa el dominio HTTPS de
Caddy). Aunque alguien llame directo a EC2, el Spring Gateway sigue exigiendo un JWT válido.

## Frontend

Compilar el frontend con la URL del API Manager:

```text
VITE_API_BASE_URL=https://<api-id>.execute-api.<region>.amazonaws.com/api
```

(`docker build --build-arg VITE_API_BASE_URL=...` en ClassFlowFront). No cambia nada en MSAL: el
frontend sigue pidiendo el scope `api://<API_CLIENT_ID>/access_as_user` y envía el access token en
`Authorization`.

## Guion de demostración (defensa)

1. **Instancia en la nube:** consola AWS → API Gateway → `classflow-api` (tipo HTTP, endpoint `execute-api`).
2. **Rutas hacia el backend:** *Routes* (los 14 prefijos) e *Integrations* (HTTP_PROXY → EC2 con `overwrite:path`).
3. **Validación JWT:** *Authorization* → `entra-jwt` (issuer del tenant, audience de la API) adjunto a todas las rutas.
4. **Rechaza inválidos:**
   ```powershell
   curl.exe -i https://<api-id>.execute-api.<region>.amazonaws.com/api/courses
   curl.exe -i -H "Authorization: Bearer token-falso" https://<api-id>.execute-api.<region>.amazonaws.com/api/courses
   ```
   Ambos responden `401 {"message":"Unauthorized"}` desde AWS.
5. **Acepta válidos:** iniciar sesión en el frontend con Entra y abrir las herramientas de desarrollo
   (pestaña *Network*): las llamadas van a `execute-api...amazonaws.com/api/...` con `Bearer` y responden 200.
   El token se puede inspeccionar en jwt.ms (`iss`, `aud`, `scp`, `roles`).
6. **Opcional:** *Monitor → Logs/Metrics* del stage para mostrar los 401 y 200.
