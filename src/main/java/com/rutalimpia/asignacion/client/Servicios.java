package com.rutalimpia.asignacion.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

// Puertos hacia Flota, Rutas y Solicitudes. La implementación HTTP está en HttpServicios.
public interface Servicios {

    List<CamionDisponible> disponibles();

    boolean reservar(Long camionId);

    void liberar(Long camionId);

    Long crearHoja(Long conductorId, Long camionId, String fecha);

    void crearParada(Long hojaId, Long solicitudId, String direccion, String tipoResiduo);

    void marcarAsignada(Long solicitudId);

    // Estado actual de la solicitud en Solicitudes (para no asignar dos veces).
    String estadoSolicitud(Long solicitudId);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record CamionDisponible(Long id, Long conductorId) {}
}
