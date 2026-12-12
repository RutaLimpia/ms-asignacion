package com.rutalimpia.asignacion.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

// Mensaje que publica ms-solicitudes en SQS.
@JsonIgnoreProperties(ignoreUnknown = true)
public record SolicitudMensaje(Long solicitudId, String folio, String direccion, String tipoResiduo) {}
