package com.rutalimpia.asignacion.service;

import com.rutalimpia.asignacion.client.Servicios;
import com.rutalimpia.asignacion.dto.SolicitudMensaje;
import com.rutalimpia.asignacion.exception.SinCamionDisponibleException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.Consumer;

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
    // registro recibe una línea con el resultado. Nunca incluye la dirección (dato personal).
    public void procesar(SolicitudMensaje m, Consumer<String> registro) {
        // SQS puede entregar el mismo mensaje dos veces. Solo se asigna si la solicitud sigue PENDIENTE:
        // ya asignada, realizada o no realizada, reenviarla no hace nada.
        String estado = servicios.estadoSolicitud(m.solicitudId());
        if (!"PENDIENTE".equals(estado)) {
            anotar(registro, m, "omitida: ya no está PENDIENTE (estado " + estado + ")");
            return;
        }
        for (Servicios.CamionDisponible c : servicios.disponibles()) {
            if (c.conductorId() == null || !servicios.reservar(c.id())) {
                continue;
            }
            Long hoja;
            try {
                hoja = servicios.crearHoja(c.conductorId(), c.id(), LocalDate.now(reloj).toString());
                servicios.crearParada(hoja, m.solicitudId(), m.direccion(), m.tipoResiduo());
                servicios.marcarAsignada(m.solicitudId());
            } catch (RuntimeException e) {
                anotar(registro, m, "error tras reservar el camión " + c.id() + ", se libera: " + e.getMessage());
                liberarSeguro(m, c.id(), e, registro);
                throw e;
            }
            anotar(registro, m, "asignada: camión " + c.id() + ", conductor " + c.conductorId() + ", hoja " + hoja);
            return;
        }
        anotar(registro, m, "sin camión disponible, se reintentará");
        throw new SinCamionDisponibleException(m.solicitudId());
    }

    // Si la liberación también falla, el error original no se pierde: queda como suprimido.
    private void liberarSeguro(SolicitudMensaje m, Long camionId, RuntimeException original,
                               Consumer<String> registro) {
        try {
            servicios.liberar(camionId);
        } catch (RuntimeException e) {
            anotar(registro, m, "no se pudo liberar el camión " + camionId + ": " + e.getMessage());
            original.addSuppressed(e);
        }
    }

    private static void anotar(Consumer<String> registro, SolicitudMensaje m, String texto) {
        registro.accept("solicitud " + m.solicitudId() + ": " + texto);
    }
}
