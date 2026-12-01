# RutaLimpia - Lambda de Asignación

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
