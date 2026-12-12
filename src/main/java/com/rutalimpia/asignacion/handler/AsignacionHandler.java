package com.rutalimpia.asignacion.handler;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rutalimpia.asignacion.client.HttpServicios;
import com.rutalimpia.asignacion.dto.SolicitudMensaje;
import com.rutalimpia.asignacion.service.AsignacionService;

// Lambda disparada por SQS (batchSize 1). Un mensaje fallido se reintenta; tras N intentos va a la DLQ.
public class AsignacionHandler implements RequestHandler<SQSEvent, Void> {

    private final AsignacionService service;
    private final ObjectMapper json = new ObjectMapper();

    public AsignacionHandler() {
        this(new AsignacionService(new HttpServicios(
                System.getenv("FLOTA_URL"),
                System.getenv("RUTAS_URL"),
                System.getenv("SOLICITUDES_URL"))));
    }

    public AsignacionHandler(AsignacionService service) {
        this.service = service;
    }

    // Los logs no incluyen el cuerpo del mensaje: lleva la dirección del vecino (dato personal).
    @Override
    public Void handleRequest(SQSEvent event, Context context) {
        LambdaLogger logger = context.getLogger();
        for (SQSEvent.SQSMessage m : event.getRecords()) {
            String intento = m.getAttributes() == null ? null : m.getAttributes().get("ApproximateReceiveCount");
            SolicitudMensaje mensaje;
            try {
                mensaje = parsear(m);
            } catch (IllegalArgumentException e) {
                logger.log("mensaje inválido: messageId=" + m.getMessageId() + ", ApproximateReceiveCount=" + intento);
                throw e;
            }
            logger.log("recibida: solicitudId=" + mensaje.solicitudId() + ", folio=" + mensaje.folio()
                    + ", ApproximateReceiveCount=" + intento);
            service.procesar(mensaje, logger::log);
        }
        return null;
    }

    private SolicitudMensaje parsear(SQSEvent.SQSMessage m) {
        try {
            return json.readValue(m.getBody(), SolicitudMensaje.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Mensaje SQS inválido (messageId " + m.getMessageId() + ")", e);
        }
    }
}
