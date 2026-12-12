package com.rutalimpia.asignacion.exception;

// Al lanzarla, SQS reintenta el mensaje. Tras maxReceiveCount pasa a la DLQ.
public class SinCamionDisponibleException extends RuntimeException {
    public SinCamionDisponibleException(Long solicitudId) {
        super("Sin camión disponible para solicitud " + solicitudId);
    }
}
