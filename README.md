# RutaLimpia - Lambda de Asignación

[![CI/CD](https://github.com/RutaLimpia/ms-asignacion/actions/workflows/ci-cd.yml/badge.svg)](https://github.com/RutaLimpia/ms-asignacion/actions/workflows/ci-cd.yml)

Función AWS Lambda que consume la cola SQS de asignación. Por cada solicitud nueva reserva un camión libre, crea la parada en la hoja de ruta del conductor y marca la solicitud como `ASIGNADA`. No es una aplicación Spring: es Java 21 puro con el runtime de Lambda.

## Flujo

1. Recibe un mensaje de SQS: `{"solicitudId", "folio", "direccion", "tipoResiduo"}`.
2. Consulta el estado de la solicitud. **Solo continúa si sigue `PENDIENTE`**: SQS puede entregar el mismo mensaje más de una vez.
3. Pide a Flota los camiones en servicio con capacidad libre y reserva un cupo en el primero con conductor (`POST /v1/flota/camiones/{id}/reservar`, atómico; 409 si se llenó mientras tanto).
4. Obtiene o crea la hoja de ruta de ese camión para el día (`POST /v1/rutas/hojas`) y crea la parada (`POST /v1/rutas/paradas`).
5. Marca la solicitud como `ASIGNADA` (`PUT /v1/solicitudes/{id}/estado`).

Si ningún camión tiene capacidad, lanza un error: SQS reintenta el mensaje cada 60 s y la solicitud sigue `PENDIENTE`. Tras `maxReceiveCount` intentos (60, cerca de 1 hora) pasa a la DLQ, desde donde se puede devolver a la cola con `aws/dlq-reprocesar.sh` (repositorio `infraestructura`). Si algo falla después de reservar, devuelve el cupo (`POST /v1/flota/camiones/{id}/liberar`) antes de propagar el error. Cuando el retiro se cierra, el cupo lo libera Rutas, no esta función.

La respuesta de Flota trae más campos (`patente`, `capacidad`, `asignados`...); la función solo usa `id` y `conductorId` e ignora el resto.

La fecha de la hoja usa la zona horaria `America/Santiago` (Lambda corre en UTC).

## Logs

Cada mensaje deja en CloudWatch (`/aws/lambda/ms-asignacion-dev-asignar`) una línea al recibirlo y otra con el resultado:

```
recibida: solicitudId=7, folio=RL-ABC, ApproximateReceiveCount=1
solicitud 7: asignada: camión 1, conductor 3, hoja 10
```

| Resultado | Línea |
|---|---|
| Ya no estaba pendiente | `solicitud N: omitida: ya no está PENDIENTE (estado X)` |
| Asignada | `solicitud N: asignada: camión X, conductor Y, hoja Z` |
| Sin camión | `solicitud N: sin camión disponible, se reintentará` |
| Error tras reservar | `solicitud N: error tras reservar el camión X, se libera: ...` |
| Falla al liberar | `solicitud N: no se pudo liberar el camión X: ...` |
| Mensaje ilegible | `mensaje inválido: messageId=..., ApproximateReceiveCount=...` |

**No se registra la dirección del vecino** (dato personal) ni el cuerpo del mensaje.

## Variables de entorno

| Variable | Valor en AWS |
|---|---|
| `FLOTA_URL`, `RUTAS_URL`, `SOLICITUDES_URL` | `http://<DNS del ALB interno>`, sin ruta |

`serverless.yml` las toma de los outputs del stack `rutalimpia-infra`; no hay que definirlas a mano. Las llamadas usan timeouts de 3 s (conexión) y 5 s (respuesta).

## Configuración de la función

| Ajuste | Valor | Motivo |
|---|---|---|
| Rol | `LabRole` | AWS Academy no permite crear roles |
| Red | `sg-lambda` y las dos subredes de la VPC | Llega al ALB interno. No necesita internet |
| Memoria y timeout | 512 MB y 29 s | El timeout es menor que el visibility timeout de la cola (60 s) |
| Disparador | cola SQS, `batchSize` 1, `maximumConcurrency` 2 | Un mensaje por ejecución y como máximo 2 a la vez |

La cola, la DLQ y el redrive policy (parámetro `MaxReceiveCount`, 60 por defecto) se crean en el repositorio `infraestructura`.

## Pruebas y empaquetado

```
mvn test
mvn package     # genera target/asignacion-0.0.1-SNAPSHOT.jar con dependencias (shade)
```

## Despliegue

Requisitos: credenciales de AWS vigentes, el stack `rutalimpia-infra` creado, el Swarm desplegado y Node.js 18 o superior.

```
mvn package
npx serverless@3.38.0 deploy --stage dev
```

La salida `AsignarFunctionArn` del stack `ms-asignacion-dev` tiene el ARN de la función.

## CI/CD

Pipeline: [`.github/workflows/ci-cd.yml`](.github/workflows/ci-cd.yml). Se ejecuta con cada push a `main` (salvo que solo cambien archivos `.md`) o a mano desde la pestaña Actions.

```
 push a main
     │
     ▼
 ┌────────────┐    ┌───────────────┐    ┌────────────────────┐    ┌────────────────────────┐
 │ test       │───►│ package       │───►│ deploy             │───►│ smoke                  │
 │ mvn verify │    │ mvn package   │    │ serverless deploy  │    │ función Active         │
 │            │    │ jar con shade │    │ --stage dev        │    │ SQS Enabled, batch 1   │
 └────────────┘    └───────────────┘    └────────────────────┘    └────────────────────────┘
```

| Etapa | Qué hace |
|---|---|
| `test` | `mvn -B verify` con Java 21. Publica los reportes de surefire y un resumen de pruebas (ejecutadas, fallidas y omitidas). |
| `package` | `mvn package`: jar con dependencias (shade), guardado como artefacto. |
| `deploy` | `npx serverless@3.38.0 deploy --stage dev` con ese jar. La red, el ALB y la cola salen de los outputs del stack `rutalimpia-infra`; al pipeline solo le hacen falta las credenciales de AWS. La carpeta `.serverless/` nunca se sube como artefacto. |
| `smoke` | Comprueba que `ms-asignacion-dev-asignar` esté `Active` y que su event source mapping con SQS esté `Enabled` con `batchSize` 1. |

- **Credenciales de AWS:** los secrets `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` y `AWS_SESSION_TOKEN` son de la organización y **cambian en cada sesión del Learner Lab**. Al iniciar el lab, desde `infraestructura`: `bash aws/actualizar-credenciales-github.sh`. Sin el lab encendido y los secrets al día, el pipeline falla.
- **Trazabilidad:** cada ejecución deja un resumen con el estado de la función, el mapeo de SQS, la última modificación y el commit.
