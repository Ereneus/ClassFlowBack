# ClassFlow Back

Sobre el Proyecto
-------
Proyecto backend compuesto por microservicios Spring Boot para gestionar funcionalidades de un sistema escolar (autenticación, académico, asistencia, mensajería, notificaciones, gateway y BFF). Orquestado con `docker-compose` para despliegue local mediante contenedores PostgreSQL por servicio.

Frontend
--------
La SPA React/Vite (integrada con Microsoft Entra ID mediante MSAL) vive en un repositorio aparte y se despliega por separado (en otra instancia). `docker-compose.yml` solo levanta el backend. En producción el frontend se compila con `VITE_API_BASE_URL` apuntando al API Manager (`https://<api-id>.execute-api.<region>.amazonaws.com/api`); en desarrollo, al API Gateway Spring (`http://localhost:8080/api`).

API Manager (AWS API Gateway)
-----------------------------
La puerta pública del backend es un AWS API Gateway HTTP API con JWT Authorizer de Microsoft Entra ID, delante del API Gateway Spring. Se crea con [scripts/aws-api-gateway.ps1](scripts/aws-api-gateway.ps1); la configuración y el guion de demostración están en [docs/API-MANAGER-AWS.md](docs/API-MANAGER-AWS.md).

Informe EP3
-----------
El informe técnico de la Evaluación Parcial 3 (Kafka) está en [docs/INFORME-EP3.md](docs/INFORME-EP3.md), con enlaces al informe y la presentación en Canva.

Repositorios relacionados
-------------------------
La mensajería se versiona y se levanta aparte del backend:

| Repositorio | Contenido |
|---|---|
| [ClassFlowKafka](https://github.com/Ereneus/ClassFlowKafka) | 3 Zookeeper, 3 brokers Kafka, creación de tópicos y Kafka UI |
| [ClassFlowRabbitMQ](https://github.com/Ereneus/ClassFlowRabbitMQ) | Cluster RabbitMQ de 2 nodos |
| [ClassFlowFront](https://github.com/Ereneus/ClassFlowFront) | Frontend React/Vite |

Cada stack corre en su propia instancia EC2 dentro de la misma VPC:

| Instancia | Repositorio | Puertos que usa el backend |
|---|---|---|
| `classflow-back` | este repositorio | — |
| `classflow-kafka` | ClassFlowKafka | `9092`, `9093`, `9094` (un broker cada uno) |
| `classflow-rabbitmq` | ClassFlowRabbitMQ | `5672` (`rabbitmq-1`), `5673` (`rabbitmq-2`) |

Los microservicios llegan a los brokers por la **IP privada** de cada instancia, definida en `.env` con `KAFKA_BOOTSTRAP_SERVERS` y `RABBITMQ_HOST`. Los Security Groups de Kafka y RabbitMQ solo aceptan esos puertos desde el Security Group del backend.

Ejecución
---------
Orden recomendado. Los microservicios reintentan la conexión a Kafka y RabbitMQ, así que no es obligatorio.

```bash
# 1) instancia classflow-kafka,    en ClassFlowKafka:    docker compose up -d
# 2) instancia classflow-rabbitmq, en ClassFlowRabbitMQ: docker compose up -d
# 3) instancia classflow-back, aquí. Completar .env a partir de .env.example:
#    KAFKA_BOOTSTRAP_SERVERS, RABBITMQ_HOST y RABBITMQ_USER/PASSWORD (iguales a ClassFlowRabbitMQ)
docker network create classflow-back-net          # una vez en la instancia
docker compose up -d --build
```

Todos los servicios usan `restart: unless-stopped`, por lo que vuelven a levantarse solos si se reinicia el servidor.

Arquitectura y servicios
------------------------
- [api-gateway](api-gateway/README.md) (puerto 8080): API Gateway (Spring Cloud Gateway).
- [ms-auth](ms-auth/README.md) (puerto 8081): Autenticación y gestión de usuarios (JWT + Spring Security).
- [ms-academic](ms-academic/README.md) (puerto 8082): Cursos, asignaturas, evaluaciones, notas.
- [ms-assistance](ms-assistance/README.md) (puerto 8083): Asistencia y anotaciones.
- [ms-message](ms-message/README.md) (puerto 8084): Mensajes y anuncios.
- [ms-notification](ms-notification/README.md) (puerto 8085): Envío de emails/alertas.
- [bff](bff/README.md) (puerto 8086): Backend-for-Frontend con endpoints agregados (dashboard).
- `ms-analytics` (puerto 8087): Consumidor Kafka; indicadores de notas y asistencia en `/api/analytics`.
- `ms-kafka-admin` (puerto 8088): Administración de tópicos y consumer groups en `/api/kafka` (solo administradores).

Estructura de Carpetas
---------------------
```
ClassFlowBack/
├── .env                               # Variables de entorno (no versionado; copiar de .env.example)
├── docker-compose.yml                 # Orquestación de servicios y bases de datos
├── README.md                          # Este archivo
├── docs/                              # API-MANAGER-AWS.md, ENTRA-AWS-HANDOFF.md, INFORME-EP3.md
├── scripts/aws-api-gateway.ps1        # Crea/actualiza el API Manager en AWS
│
├── api-gateway/                       # Spring Cloud Gateway (puerto 8080)
│   ├── pom.xml, Dockerfile, mvnw
│   └── src/main/java/com/ohiggins/classflow/gateway/
│       ├── GatewayServiceApplication.java
│       ├── config/                    # CorsConfig, SwaggerConfig
│       ├── security/                  # SecurityConfig (local), EntraSecurityConfig (JWT de Entra)
│       └── exception/                 # GlobalExceptionHandler, ErrorResponse
│
├── bff/                               # Backend-for-Frontend (puerto 8086)
│   ├── pom.xml, Dockerfile, mvnw
│   └── src/main/java/com/ohiggins/classflow/bff/
│       ├── BffServiceApplication.java
│       ├── controller/                # DashboardController
│       ├── service/                   # DashboardService
│       ├── dto/                       # DashboardResponse
│       ├── config/                    # WebClientConfig, SwaggerConfig
│       ├── security/                  # SecurityConfig (filtro JWT)
│       └── exception/                 # GlobalExceptionHandler, ErrorResponse
│
├── ms-auth/                           # Autenticación y usuarios (puerto 8081)
│   ├── pom.xml, Dockerfile, mvnw
│   └── src/main/java/com/ohiggins/classflow/auth/
│       ├── AuthServiceApplication.java
│       ├── controller/                # AuthController (local), EntraAuthController (/me, /validate)
│       ├── service/                   # AuthService, UserService, PasswordResetService, ExternalIdentityService
│       ├── repository/                # UserRepository, UserIdentityRepository, PasswordResetTokenRepository
│       ├── entity/                    # User, Role, UserIdentity, PasswordResetToken
│       ├── dto/                       # LoginRequestDTO, LoginResponseDTO, etc.
│       ├── security/                  # JwtTokenProvider, SecurityConfig, EntraSecurityConfig
│       ├── config/                    # SwaggerConfig
│       ├── exception/                 # GlobalExceptionHandler, ErrorResponse
│       └── resources/db/migration/    # 9 migraciones Flyway (V1–V9)
│
├── ms-academic/                       # Cursos, evaluaciones, notas (puerto 8082)
│   ├── pom.xml, Dockerfile, mvnw
│   └── src/main/java/com/ohiggins/classflow/academic/
│       ├── AcademicServiceApplication.java
│       ├── controller/                # 4 controladores
│       ├── service/                   # 4 servicios
│       ├── repository/                # 4 repositorios
│       ├── entity/                    # Course, Evaluation, Grade, Subject
│       ├── dto/                       # CourseDTO, EvaluationDTO, GradeDTO, SubjectDTO
│       ├── event/, messaging/         # GradeEvent y su productor Kafka
│       ├── config/                    # SwaggerConfig, KafkaProducerConfig
│       ├── security/                  # JwtAuthenticationFilter, SecurityConfig
│       └── exception/                 # GlobalExceptionHandler, ErrorResponse
│
├── ms-assistance/                     # Asistencia y anotaciones (puerto 8083)
│   ├── pom.xml, Dockerfile, mvnw
│   └── src/main/java/com/ohiggins/classflow/assistance/
│       ├── AssistanceServiceApplication.java
│       ├── controller/                # AttendanceController, AnnotationController
│       ├── service/                   # AttendanceService, AnnotationService
│       ├── repository/                # 2 repositorios
│       ├── entity/                    # Attendance, Annotation
│       ├── dto/                       # AttendanceDTO, AnnotationDTO, etc.
│       ├── event/, messaging/         # AttendanceEvent y su productor Kafka
│       ├── config/                    # SwaggerConfig, KafkaProducerConfig
│       ├── security/                  # JwtAuthenticationFilter, SecurityConfig
│       └── exception/                 # GlobalExceptionHandler, ErrorResponse
│
├── ms-message/                        # Mensajes y anuncios (puerto 8084)
│   ├── pom.xml, Dockerfile, mvnw
│   └── src/main/java/com/ohiggins/classflow/message/
│       ├── MessageServiceApplication.java
│       ├── controller/                # MessageController, AnnouncementController, RabbitMqAdminController
│       ├── service/                   # MessageService, AnnouncementService, RabbitMessageProducer, RabbitAdminService
│       ├── repository/                # 2 repositorios
│       ├── entity/                    # Message, Announcement
│       ├── dto/                       # MessageDTO, AnnouncementDTO, etc.
│       ├── event/                     # Eventos RabbitMQ (mensaje creado, anuncio, mensaje leído)
│       ├── config/                    # SwaggerConfig, RabbitMqConfig (3 colas + DLQ), RabbitMqProperties
│       ├── security/                  # JwtAuthenticationFilter, SecurityConfig
│       └── exception/                 # GlobalExceptionHandler, ErrorResponse
│
├── ms-notification/                   # Notificaciones (puerto 8085)
│   ├── pom.xml, Dockerfile, mvnw
│   └── src/main/java/com/ohiggins/classflow/notification/
│       ├── NotificationServiceApplication.java
│       ├── controller/                # NotificationController
│       ├── service/                   # NotificationService, EmailService, AcademicEventNotificationService
│       ├── repository/                # NotificationRepository
│       ├── entity/                    # Notification
│       ├── dto/                       # EmailRequestDTO, AlertRequestDTO, etc.
│       ├── enums/                     # NotificationType
│       ├── event/                     # RabbitNotificationListener (3 colas, ACK manual)
│       ├── kafka/                     # AcademicEventsKafkaListener (grupo classflow-notification)
│       ├── config/                    # SwaggerConfig, RabbitMqConfig, KafkaConsumerConfig
│       ├── security/                  # JwtAuthenticationFilter, SecurityConfig
│       └── exception/                 # GlobalExceptionHandler, ErrorResponse
│
├── ms-analytics/                      # Analítica en streaming (puerto 8087)
│   └── src/main/java/com/ohiggins/classflow/analytics/
│       ├── kafka/                     # AnalyticsKafkaListener (grupo classflow-analytics)
│       ├── service/                   # AcademicAnalyticsService (proyección en memoria)
│       └── controller/                # AnalyticsController (/api/analytics)
│
├── ms-kafka-admin/                    # Administración de Kafka (puerto 8088)
│   └── src/main/java/com/ohiggins/classflow/kafkaadmin/
│       ├── service/                   # KafkaAdminService (AdminClient)
│       └── controller/                # KafkaAdminController (/api/kafka)
│
└── k8s/                               # Manifiestos de Kubernetes (sin ms-analytics ni ms-kafka-admin)
    ├── namespace.yml, secret.yml, configmap.yml
    ├── api-gateway.yml, bff.yml, frontend.yml
    ├── ms-*.yml                       # Un deployment por microservicio
    ├── ingress-traefik*.yml
    └── databases/                     # Manifiestos de las 5 bases de datos
```

Archivos clave
-------------
- Orquestación: [docker-compose.yml](docker-compose.yml#L1-L200)
- Configuración por servicio: `application.yml` / `application.properties` y `application-docker.yml` (ver carpetas de cada servicio).
- Migraciones Flyway: `src/main/resources/db/migration` en cada servicio.

Requisitos
----------
- JDK 25
- Maven (o usar `./mvnw` incluido)
- Docker and Docker Compose (para ejecutar con contenedores)

Obtener el código
-----------------

**Opción 1: Clonar desde GitHub**
```bash
git clone https://github.com/Ereneus/ClassFlowBack.git
cd ClassFlowBack
```

**Opción 2: Descargar como ZIP**
1. Ve a https://github.com/Ereneus/ClassFlowBack
2. Haz clic en el botón verde "Code"
3. Selecciona "Download ZIP"
4. Extrae el archivo en tu directorio de trabajo
5. Abre la carpeta en tu editor (VS Code, IntelliJ, etc.)

Inicio rápido (desarrollo con Maven)
----------------------------------
Desde la raíz de cada servicio (ej. `ms-auth`) ejecutar:

```bash
./mvnw spring-boot:run
```

Inicio rápido (con Docker Compose)
---------------------------------
Levanta todos los servicios y bases de datos PostgreSQL definidos en `docker-compose.yml`:

```bash
docker compose up --build
```

Sin un perfil activo, el gateway, BFF y `ms-auth` usan Entra por defecto. Compose activa `docker,entra` en esos servicios; los demás microservicios conservan `docker` y validan el access token a través de `ms-auth`.

Preparacion para Microsoft Entra ID
-----------------------------------
Para ejecutar el backend con Microsoft Entra ID, configura `.env` a partir de `.env.example`. Compose activa los perfiles Entra por defecto en gateway, BFF y `ms-auth`; el issuer y audience son obligatorios también al ejecutar esos servicios directamente:

```bash
docker compose up --build
```

El perfil `entra` valida firma, issuer, expiración y audience del access token usando las claves públicas de Microsoft. El frontend obtiene el access token mediante MSAL y solicita el scope configurado en `VITE_ENTRA_API_SCOPE`.

El modo local solo se activa mediante una selección explícita del perfil `local`; no es el modo predeterminado.

RabbitMQ
--------
- El cluster de 2 nodos (`rabbitmq-1`, `rabbitmq-2`, la base de la EP2) está en el repositorio [ClassFlowRabbitMQ](https://github.com/Ereneus/ClassFlowRabbitMQ), junto con su configuración, paneles de administración y pruebas.
- `ms-message` y `ms-notification` reciben los 2 nodos en `RABBITMQ_URL` (separados por coma), eligen uno al azar (`address-shuffle-mode=random`) y reconectan al otro si se cae. `RABBITMQ_USER` y `RABBITMQ_PASSWORD` del `.env` deben coincidir con los de ClassFlowRabbitMQ.
- Topología: dos exchanges de trabajo (uno **topic** y uno **direct**) y tres colas, cada una con su DLQ propia:

  | Exchange (tipo) | Routing / binding key | Cola | DLQ | Publica | Consume |
  |---|---|---|---|---|---|
  | `classflow.events` (topic) | `message.created` | `classflow.messages.created` | `classflow.messages.dlq` | `MessageService.send` | Avisa al destinatario del mensaje nuevo |
  | `classflow.events` (topic) | publica `announcement.published`, enlaza `announcement.*` | `classflow.announcements.published` | `classflow.announcements.dlq` | `AnnouncementService.create` | Notificación del anuncio (del curso o general) |
  | `classflow.direct` (direct) | `message.read` | `classflow.messages.read` | `classflow.messages.read.dlq` | `MessageService.markAsRead` (solo la primera lectura) | Avisa al remitente que su mensaje fue leído |

  Las tres colas tienen `x-dead-letter-exchange=classflow.dlx` (topic) y como `x-dead-letter-routing-key` el nombre de su DLQ, así cada flujo tiene su propia carta muerta.
- Si RabbitMQ no está disponible, el dato se guarda igual y el error de publicación queda en el log de `ms-message` (el evento no se reintenta).
- Ambos servicios declaran la misma topología (`RabbitMqConfig`, un bean `Declarables`), así que pueden arrancar en cualquier orden.
- Los nombres de exchanges, colas y routing keys están centralizados en `application.properties` (`classflow.rabbitmq.*`) y se leen con `RabbitMqProperties` en ambos servicios.
- `ms-notification` confirma cada mensaje de forma manual (`acknowledge-mode=manual`): `basicAck` si se procesa bien; `basicNack` sin reencolar si el evento es inválido; un error al procesar se reencola una vez y, si vuelve a fallar, se rechaza. Las tres colas siguen la misma política. Los mensajes rechazados pasan por `classflow.dlx` a la DLQ de su cola, donde quedan para revisarlos desde el panel de RabbitMQ.
- La administración AMQP está encapsulada en `RabbitAdminService`; `RabbitMqAdminController` solo valida los parámetros (Bean Validation) y delega.
- Los administradores pueden administrar AMQP (también a través del gateway) mediante:
  - `POST/DELETE /api/rabbitmq/queues/{name}` (`?durable=true|false`)
  - `POST/DELETE /api/rabbitmq/exchanges/{name}` (`?type=topic|direct|fanout|headers&durable=true|false`)
  - `POST/DELETE /api/rabbitmq/bindings/{exchange}/{queue}` (`?routingKey=...`)

  Los nombres admiten letras, números y `. _ : -`. Los recursos de ClassFlow (los exchanges `classflow.events`, `classflow.direct` y `classflow.dlx`, las tres colas y sus tres DLQ) están reservados y responden 409; sí se puede enlazar una cola propia a `classflow.events`. Si el broker no responde se devuelve 503.
- Para Kubernetes, crear el secreto una sola vez (no está en `k8s/secret.yml` para que `kubectl apply` no sobrescriba la URL real):

  ```bash
  kubectl -n classflow create secret generic classflow-rabbitmq-secret \
    --from-literal=RABBITMQ_URL='amqps://usuario:clave@host/vhost'
  ```

  La referencia es opcional: si el secreto no existe, los pods arrancan igual.
- Sin broker, `/actuator/health` de `ms-message` y `ms-notification` informa `DOWN` por el componente `rabbit`; los probes de Kubernetes usan TCP y no se ven afectados.

Kafka (streaming y analítica)
-----------------------------
Kafka complementa a RabbitMQ sin reemplazarlo: RabbitMQ sigue llevando los mensajes internos (comandos punto a punto con DLQ), y Kafka lleva el **flujo de eventos académicos**. Varios consumidores independientes leen ese flujo, y se puede volver a leer para reconstruir estado o hacer analítica.

```
ms-academic ──GradeEvent──►  classflow.academic.grades       ─┬─► ms-notification (group classflow-notification) ─► notificaciones
ms-assistance ─AttendanceEvent► classflow.assistance.attendance ─┴─► ms-analytics    (group classflow-analytics)    ─► /api/analytics
                                          │ fallos tras reintentos
                                          └─► <topico>.DLT
ms-kafka-admin ──AdminClient──► tópicos, configuraciones, particiones y consumer groups
```

**Infraestructura:** el cluster (3 Zookeeper, 3 brokers, `kafka-init` con el script de tópicos y Kafka UI) está en el repositorio [ClassFlowKafka](https://github.com/Ereneus/ClassFlowKafka). Su README explica el rol de cada nodo, los listeners, la creación de tópicos y los comandos de supervisión. Los microservicios se conectan con `KAFKA_BOOTSTRAP_SERVERS` (`<IP privada de classflow-kafka>:9092,:9093,:9094`).

**Tópicos** (todos con 3 particiones, RF 3 y `min.insync.replicas=2`; los parámetros están en `kafka/create-topics.sh` de ClassFlowKafka):

| Tópico | Key | Política | Motivo |
|---|---|---|---|
| `classflow.academic.grades` | `gradeId` | `compact,delete`, 180 días | Guarda el estado: conserva la última versión de cada nota |
| `classflow.assistance.attendance` | `studentId` | `delete`, 30 días / 1 GiB | Bitácora de eventos, en orden por estudiante |
| `*.DLT` | la del mensaje original | `delete`, 14 días | Mensajes defectuosos, guardados para analizarlos o reprocesarlos |

**Estructura de los eventos**

Los eventos son `record` de Java. El productor los define en `event/` y cada consumidor tiene su propia copia en `kafka/event/`, con Bean Validation. Viajan como JSON plano, sin headers de tipo Java, así que un consumidor en otro lenguaje los puede leer igual. Los instantes van en ISO-8601 UTC y las fechas como `YYYY-MM-DD`. Todos los eventos comparten tres campos: `eventId`, `eventType` y `occurredAt`.

`GradeEvent`: tópico `classflow.academic.grades`, key `gradeId`. Lo publica `GradeService` (ms-academic) al crear, corregir o eliminar una nota.

| Campo | Tipo | Obligatorio | Para qué sirve |
|---|---|---|---|
| `eventId` | `String` (UUID) | Sí | Identifica el evento. Aparece en los logs de productor y consumidores para seguirlo de punta a punta. |
| `eventType` | `GRADE_CREATED` \| `GRADE_UPDATED` \| `GRADE_DELETED` | Sí | Qué pasó con la nota. ms-notification avisa en `CREATED` y `UPDATED`; ms-analytics quita la nota en `DELETED`. |
| `gradeId` | `Long` | Sí | Nota afectada. Es la key: todas las versiones de una nota van a la misma partición, en orden, y la compactación conserva la última. |
| `studentId` | `Long` | Sí | Estudiante calificado: a quién notificar y con qué promedio agrupar. |
| `evaluationId` | `Long` | No | Evaluación de la nota. |
| `evaluationName` | `String` | No | Nombre de la evaluación. Va dentro del evento para que el consumidor arme el aviso sin consultar ms-academic. |
| `subjectId` | `Long` | No | Asignatura. Con este campo ms-analytics calcula el promedio por asignatura. |
| `score` | `Double` (≥ 0) | No | Nota obtenida. |
| `maxScore` | `Double` (≥ 0) | No | Nota máxima de la evaluación, para calcular el porcentaje de logro. |
| `occurredAt` | `Instant` | Sí | Cuándo ocurrió el cambio. ms-analytics descarta un evento más antiguo que el estado que ya tiene, por ejemplo al releer el tópico. |

```json
{
  "eventId": "3f6c2a9e-8d0b-4b7e-9a51-2c1f0e7d4b10",
  "eventType": "GRADE_CREATED",
  "gradeId": 42,
  "studentId": 7,
  "evaluationId": 3,
  "evaluationName": "Prueba 1",
  "subjectId": 2,
  "score": 6.5,
  "maxScore": 7.0,
  "occurredAt": "2026-11-25T16:20:00.123Z"
}
```

`AttendanceEvent`: tópico `classflow.assistance.attendance`, key `studentId`. Lo publica `AttendanceService` (ms-assistance) al registrar o corregir una asistencia.

| Campo | Tipo | Obligatorio | Para qué sirve |
|---|---|---|---|
| `eventId` | `String` (UUID) | Sí | Identifica el evento en los logs. |
| `eventType` | `ATTENDANCE_REGISTERED` \| `ATTENDANCE_UPDATED` | Sí | Registro nuevo o corrección de uno existente. |
| `attendanceId` | `Long` | Sí | Registro afectado. ms-analytics actualiza por este id, así que una corrección reemplaza al registro anterior en vez de sumarse. |
| `studentId` | `Long` | Sí | Estudiante. Es la key: los eventos de un estudiante van a la misma partición y se procesan en orden. |
| `courseId` | `Long` | Sí | Curso, para la asistencia por curso. |
| `date` | `LocalDate` | Sí | Día de clases. |
| `present` | `Boolean` | Sí | Si asistió. ms-notification solo avisa las ausencias. |
| `justification` | `String` | No | Justificación de la ausencia. Cambia el texto del aviso y cuenta como ausencia justificada en la analítica. |
| `occurredAt` | `Instant` | Sí | Cuándo ocurrió el cambio (mismo uso que en `GradeEvent`). |

```json
{
  "eventId": "b1e0d7c4-5a2f-4f0e-8c3d-6a9b7e2f1d05",
  "eventType": "ATTENDANCE_REGISTERED",
  "attendanceId": 118,
  "studentId": 7,
  "courseId": 1,
  "date": "2026-11-25",
  "present": false,
  "justification": null,
  "occurredAt": "2026-11-25T11:05:42.871Z"
}
```

Un evento al que le falta un campo obligatorio no se reintenta: va directo a `<tópico>.DLT`.

**Productores** (`ms-academic`: `GradeEventProducer`; `ms-assistance`: `AttendanceEventProducer`):
- Usan DTO tipados (`GradeEvent`, `AttendanceEvent`) serializados a JSON sin headers de tipo Java. Las fechas van en ISO-8601.
- Configuración: `acks=all`, idempotencia, `lz4`, `linger.ms=10` y `max.block.ms=5000`. Si Kafka no responde, la operación HTTP no falla y el error queda en el log (best-effort, igual que con RabbitMQ).

**Consumidores** (`@KafkaListener` con `ConsumerRecord`; la lógica de negocio está en servicios aparte):
- `ms-notification` → `AcademicEventsKafkaListener` → `AcademicEventNotificationService`. Avisa al estudiante cuando se publica o corrige una nota, o cuando se registra una inasistencia.
- `ms-analytics` → `AnalyticsKafkaListener` → `AcademicAnalyticsService`. Mantiene una proyección en memoria (idempotente, actualizada por id) que reconstruye al arrancar releyendo los tópicos. La expone en `GET /api/analytics/summary`, `/students/{id}/grades`, `/students/{id}/attendance`, `/subjects/{id}/grades`, `/courses/attendance` y `/courses/{id}/attendance` (para docentes y administradores).
- **Consumer groups:** cada servicio tiene su grupo, así que los dos reciben todos los eventos y avanzan con offsets propios. Dentro de un grupo, `concurrency=3` asigna un hilo por partición. Si se levantan más instancias de `ms-notification`, se reparten las particiones (asignación `CooperativeStickyAssignor`).
- **Errores** (`KafkaConsumerConfig`):
  - `ErrorHandlingDeserializer` evita que un JSON corrupto detenga el consumidor.
  - El payload se valida con Bean Validation.
  - `DefaultErrorHandler` reintenta con backoff exponencial (1 s, 2 s, 4 s) y deja un log con tópico, partición y offset.
  - Al agotar los reintentos, `DeadLetterPublishingRecoverer` publica el mensaje en `<tópico>.DLT` con headers que indican la causa. Los payloads inválidos y los JSON corruptos van directo al DLT, sin reintentos.

**Administración** (`ms-kafka-admin`, puerto 8088, solo `ADMINISTRATOR`, también a través del gateway):
- `GET /api/kafka/cluster`: brokers y controller.
- `GET /api/kafka/topics` · `GET /api/kafka/topics/{name}?includeDefaults=true`: particiones, líder, réplicas, ISR y configuración.
- `POST /api/kafka/topics` con `{"name","partitions","replicationFactor","configs":{...}}`.
- `PATCH /api/kafka/topics/{name}/configs` con `{"set":{"retention.ms":"..."},"reset":["cleanup.policy"]}`.
- `POST /api/kafka/topics/{name}/partitions` con `{"totalCount":6}`.
- `DELETE /api/kafka/topics/{name}`. Los tópicos de ClassFlow y los internos (`__*`) están protegidos y responden 409.
- `GET /api/kafka/consumer-groups` · `GET /api/kafka/consumer-groups/{id}`: miembros, particiones asignadas, offsets y lag.
- `POST /api/kafka/consumer-groups/{id}/reset-offsets` con `{"topic","strategy":"EARLIEST|LATEST"}`. Solo funciona con el grupo detenido.
- `DELETE /api/kafka/consumer-groups/{id}`.
- Si el clúster no responde se devuelve 503. Los errores del broker se traducen así: 404 si no existe, 409 si hay conflicto y 400 si la configuración es inválida.

Bases de datos y migraciones
---------------------------
- En desarrollo los servicios usan H2 en memoria. En Docker se usan contenedores Postgres dedicados por servicio (p. ej. `auth-db`).
- Flyway está habilitado y las migraciones se almacenan en `src/main/resources/db/migration` (archivos `V1__...`, `V2__...`, ...). Revisar dichos archivos para el esquema y datos seed.

Endpoints principales (resumen)
------------------------------

- Auth (`/api/auth`): en modo local, `POST /login`, `POST /register`, `GET /validate` y gestion de usuarios; en modo Entra, `GET /me` y `GET /validate` aceptan access tokens de Microsoft. Login, registro y cambio de contrasena locales quedan deshabilitados con Entra.
- Academic (`/api/courses`, `/api/subjects`, `/api/evaluations`, `/api/grades`): CRUD estándar (GET, POST, PUT, DELETE) y consultas por relaciones (ej. `/api/subjects/course/{courseId}`).
- Assistance (`/api/attendance`, `/api/annotations`): registro y consultas por estudiante, curso y fecha.
- Message (`/api/messages`, `/api/announcements`): envío, listado, marcar como leído, anuncios activos.
- Notification (`/api/notifications`): `POST /email`, `POST /alert`, `POST /create`, `GET /user/{userId}`, `PUT /{id}/sent`.
- BFF (`/api/bff`): endpoints de dashboard agregados (p. ej. `/api/bff/dashboard/{userId}`, `/api/bff/dashboard/stats/{userId}`).

Build y creación de imágenes Docker
----------------------------------
- Cada servicio incluye un `Dockerfile` y `mvnw` para construir el JAR y generar la imagen.
- Ejemplo (desde la raíz):

```bash
docker build -t ms-auth:local ./ms-auth
```

Pruebas
------
- Hay clases de prueba en `src/test/java` para cada servicio. Ejecutar pruebas con Maven:

```bash
./mvnw test
```

Consideraciones de seguridad y configuración
-------------------------------------------
- Con el perfil `entra` (el predeterminado) los tokens los emite Microsoft Entra ID. El JWT propio de `ms-auth` solo se usa en el perfil `local`; su clave viene de `JWT_SECRET` en `.env` y el servicio no arranca sin ella.
- `ms-notification` incluye parámetros SMTP de ejemplo en `application.properties` — no dejar credenciales en claro.
- Glitchtip (http://localhost:8000) es un servicio de error tracking self-hospedado compatible con Sentry. La primera vez que accedas debes crear una cuenta, organización y proyecto, y copiar el DSN generado a `SENTRY_DSN` en `.env`.

Archivos y referencias rápidas
-----------------------------
- `docker-compose.yml` — orquestación
- `*/pom.xml` — dependencias y Java/Spring Boot
- `*/src/main/resources/application-docker.yml` — configuración para contenedores
- `*/src/main/resources/db/migration` — migraciones Flyway
- `*/src/main/java/*/controller` — controladores y endpoints

Diagramas
---------
Arquitectura (visión general):
<img width="1218" height="523" alt="Captura de pantalla 2026-05-15 163922" src="https://github.com/user-attachments/assets/3803f878-ad8a-4aa0-9678-34e6a7b6e317" />


Secuencia: flujo de autenticación (simplificado)
<img width="1361" height="670" alt="Captura de pantalla 2026-05-15 163802" src="https://github.com/user-attachments/assets/e897da4b-dc04-40fb-9c31-293bbc5121d9" />


Ejemplos prácticos
------------------
Comandos útiles:

```bash
# Construir todos los módulos (desde la raíz)
./mvnw -T 1C -DskipTests package

# Ejecutar todos los servicios en contenedores
docker compose up --build

# Ejecutar un servicio localmente (ej. ms-auth)
cd ms-auth
../mvnw spring-boot:run
```

Ejemplos `curl` (gateway en `localhost:8080` o directamente al servicio por su puerto):

```bash
# 1) Login (Auth) -> obtiene JWT
curl -X POST http://localhost:8081/api/auth/login \
	-H "Content-Type: application/json" \
	-d '{"email":"admin@example.com","password":"password"}'

# 2) Crear usuario (registro)
curl -X POST http://localhost:8081/api/auth/register \
	-H "Content-Type: application/json" \
	-d '{"firstName":"Luis","lastName":"Martín","idNumber":"10000010","email":"luis.martin@example.com","password":"password","role":"TEACHER"}'

# 3) Dashboard BFF (ejemplo de uso con token)
curl -X GET http://localhost:8086/api/bff/dashboard/1 \
	-H "Authorization: Bearer <TOKEN_OBTENIDO>"

# 4) Enviar mensaje (Message Service)
curl -X POST http://localhost:8084/api/messages/send \
	-H "Content-Type: application/json" \
	-d '{"senderId":1,"receiverId":2,"subject":"Prueba","body":"Hola"}'

# 5) Enviar email (Notification Service)
curl -X POST http://localhost:8085/api/notifications/email \
	-H "Content-Type: application/json" \
	-d '{"to":"destino@example.com","subject":"Asunto prueba","body":"Cuerpo del mensaje"}'
```

Notas sobre perfiles y configuración
-----------------------------------
- Para ejecución dentro de Docker, los servicios usan el perfil `docker` (configuración en `application-docker.yml`); `api-gateway`, `bff` y `ms-auth` usan además `entra` (`docker,entra`).
- No commits de secretos: sustituir `JWT_SECRET` y credenciales SMTP por variables de entorno o usar un vault.


