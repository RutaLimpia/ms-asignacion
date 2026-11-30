package com.rutalimpia.asignacion;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.fasterxml.jackson.databind.ObjectMapper;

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

    @Override
    public Void handleRequest(SQSEvent event, Context context) {
        for (SQSEvent.SQSMessage m : event.getRecords()) {
            service.procesar(parsear(m.getBody()));
        }
        return null;
    }

    private SolicitudMensaje parsear(String body) {
        try {
            return json.readValue(body, SolicitudMensaje.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("Mensaje SQS inválido: " + body, e);
        }
    }
}
