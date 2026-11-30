# RutaLimpia - Lambda de Asignación

Función AWS Lambda que consume la cola SQS de asignación. Por cada solicitud nueva reserva un camión libre, crea la parada en la hoja de ruta del conductor y marca la solicitud como `ASIGNADA`. No es una aplicación Spring: es Java 21 puro con el runtime de Lambda.

## Flujo

1. Recibe un mensaje de SQS: `{"solicitudId", "folio", "direccion", "tipoResiduo"}`.
2. Consulta el estado de la solicitud. **Solo continúa si sigue `PENDIENTE`**: SQS puede entregar el mismo mensaje más de una vez.
3. Pide a Flota los camiones disponibles y reserva el primero con conductor (`POST /v1/flota/camiones/{id}/reservar`, atómico; 409 si otro proceso lo tomó).
4. Obtiene o crea la hoja de ruta del conductor para el día (`POST /v1/rutas/hojas`) y crea la parada (`POST /v1/rutas/paradas`).
5. Marca la solicitud como `ASIGNADA` (`PUT /v1/solicitudes/{id}/estado`).

Si no hay camión disponible, lanza un error: SQS reintenta el mensaje y, tras varios intentos, lo envía a la DLQ. Si algo falla después de reservar, libera el camión antes de propagar el error.

La fecha de la hoja usa la zona horaria `America/Santiago` (Lambda corre en UTC).

## Variables de entorno

| Variable | Valor |
|---|---|
| `FLOTA_URL` | Base del ALB interno, sin ruta (ej. `http://<dns-alb>`) |
| `RUTAS_URL` | Base del ALB interno, sin ruta |
| `SOLICITUDES_URL` | Base del ALB interno, sin ruta |
| `SQS_ARN` | ARN de la cola de asignación (para el trigger en `serverless.yml`) |

Las llamadas a los servicios usan timeouts de 3 s (conexión) y 5 s (respuesta).

## Pruebas y empaquetado

```
mvn test
mvn package     # genera target/asignacion-0.0.1-SNAPSHOT.jar con dependencias (shade)
```

## Despliegue

```
npx serverless@3.38.0 deploy --stage dev
```

Configurar en la cola SQS: redrive policy hacia la DLQ (`maxReceiveCount` 5) y visibility timeout mayor al timeout de la Lambda (29 s).
