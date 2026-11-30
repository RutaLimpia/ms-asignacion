package com.rutalimpia.asignacion;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

public class AsignacionService {

    // Zona horaria del negocio: la Lambda corre en UTC y la fecha de la hoja debe ser la local.
    private static final ZoneId ZONA_NEGOCIO = ZoneId.of("America/Santiago");

    private final Servicios servicios;
    private final Clock reloj;

    public AsignacionService(Servicios servicios) {
        this(servicios, Clock.system(ZONA_NEGOCIO));
    }

    public AsignacionService(Servicios servicios, Clock reloj) {
        this.servicios = servicios;
        this.reloj = reloj;
    }

    // Reserva el primer camión libre con conductor y registra la parada en su hoja.
    // Si algo falla después de reservar, el camión se libera antes de propagar el error.
    public void procesar(SolicitudMensaje m) {
        // SQS puede entregar el mismo mensaje dos veces. Solo se asigna si la solicitud sigue PENDIENTE:
        // ya asignada, realizada o no realizada, reenviarla no hace nada.
        if (!"PENDIENTE".equals(servicios.estadoSolicitud(m.solicitudId()))) {
            return;
        }
        for (Servicios.CamionDisponible c : servicios.disponibles()) {
            if (c.conductorId() == null || !servicios.reservar(c.id())) {
                continue;
            }
            try {
                Long hoja = servicios.crearHoja(c.conductorId(), c.id(), LocalDate.now(reloj).toString());
                servicios.crearParada(hoja, m.solicitudId(), m.direccion(), m.tipoResiduo());
                servicios.marcarAsignada(m.solicitudId());
            } catch (RuntimeException e) {
                liberarSeguro(c.id(), e);
                throw e;
            }
            return;
        }
        throw new SinCamionDisponibleException(m.solicitudId());
    }

    // Si la liberación también falla, el error original no se pierde: queda como suprimido.
    private void liberarSeguro(Long camionId, RuntimeException original) {
        try {
            servicios.liberar(camionId);
        } catch (RuntimeException e) {
            original.addSuppressed(e);
        }
    }
}
