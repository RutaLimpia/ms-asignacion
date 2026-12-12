package com.rutalimpia.asignacion.service;

import com.rutalimpia.asignacion.client.Servicios;
import com.rutalimpia.asignacion.dto.SolicitudMensaje;
import com.rutalimpia.asignacion.exception.SinCamionDisponibleException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AsignacionServiceTest {

    private final Servicios servicios = mock(Servicios.class);
    private final AsignacionService service = new AsignacionService(servicios);
    private final SolicitudMensaje msg = new SolicitudMensaje(7L, "RL-ABC", "Calle 1", "VIDRIO");
    private final List<String> log = new ArrayList<>();

    @BeforeEach
    void solicitudPendientePorDefecto() {
        when(servicios.estadoSolicitud(anyLong())).thenReturn("PENDIENTE");
    }

    @Test
    void asignaPrimerCamionLibreYRegistraParada() {
        when(servicios.disponibles()).thenReturn(List.of(
                new Servicios.CamionDisponible(1L, 3L),
                new Servicios.CamionDisponible(2L, 4L)));
        when(servicios.reservar(1L)).thenReturn(true);
        when(servicios.crearHoja(eq(3L), eq(1L), anyString())).thenReturn(10L);

        service.procesar(msg, log::add);

        verify(servicios).crearParada(10L, 7L, "Calle 1", "VIDRIO");
        verify(servicios).marcarAsignada(7L);
        verify(servicios, never()).reservar(2L);
        verify(servicios, never()).liberar(any());
        assertThat(log).containsExactly("solicitud 7: asignada: camión 1, conductor 3, hoja 10");
    }

    @Test
    void saltaCamionYaReservadoPorOtroProceso() {
        when(servicios.disponibles()).thenReturn(List.of(
                new Servicios.CamionDisponible(1L, 3L),
                new Servicios.CamionDisponible(2L, 4L)));
        when(servicios.reservar(1L)).thenReturn(false);
        when(servicios.reservar(2L)).thenReturn(true);
        when(servicios.crearHoja(eq(4L), eq(2L), anyString())).thenReturn(11L);

        service.procesar(msg, log::add);

        verify(servicios).crearParada(11L, 7L, "Calle 1", "VIDRIO");
    }

    @Test
    void saltaCamionSinConductor() {
        when(servicios.disponibles()).thenReturn(List.of(new Servicios.CamionDisponible(1L, null)));

        assertThatThrownBy(() -> service.procesar(msg, log::add)).isInstanceOf(SinCamionDisponibleException.class);
        verify(servicios, never()).reservar(any());
    }

    @Test
    void solicitudYaAsignadaNoHaceNada() {
        when(servicios.estadoSolicitud(7L)).thenReturn("ASIGNADA");

        service.procesar(msg, log::add);

        verify(servicios, never()).reservar(any());
        verify(servicios, never()).crearHoja(any(), any(), any());
        assertThat(log).containsExactly("solicitud 7: omitida: ya no está PENDIENTE (estado ASIGNADA)");
    }

    @Test
    void reentregaDeSolicitudYaCerradaNoHaceNada() {
        when(servicios.estadoSolicitud(7L)).thenReturn("REALIZADA");

        service.procesar(msg, log::add);

        verify(servicios, never()).reservar(any());
        verify(servicios, never()).crearHoja(any(), any(), any());
    }

    @Test
    void fechaDeLaHojaEsLaDelNegocioNoLaUtc() {
        // 2026-01-02 02:30 UTC = 2026-01-01 23:30 en Santiago (verano, UTC-3).
        Clock reloj = Clock.fixed(Instant.parse("2026-01-02T02:30:00Z"), ZoneId.of("America/Santiago"));
        AsignacionService conReloj = new AsignacionService(servicios, reloj);
        when(servicios.disponibles()).thenReturn(List.of(new Servicios.CamionDisponible(1L, 3L)));
        when(servicios.reservar(1L)).thenReturn(true);
        when(servicios.crearHoja(eq(3L), eq(1L), anyString())).thenReturn(10L);

        conReloj.procesar(msg, log::add);

        verify(servicios).crearHoja(3L, 1L, "2026-01-01");
    }

    @Test
    void errorDeLiberarNoTapaElErrorOriginal() {
        when(servicios.disponibles()).thenReturn(List.of(new Servicios.CamionDisponible(1L, 3L)));
        when(servicios.reservar(1L)).thenReturn(true);
        when(servicios.crearHoja(eq(3L), eq(1L), anyString())).thenThrow(new IllegalStateException("rutas"));
        doThrow(new RuntimeException("flota")).when(servicios).liberar(1L);

        Throwable t = catchThrowable(() -> service.procesar(msg, log::add));

        assertThat(t).isInstanceOf(IllegalStateException.class).hasMessage("rutas");
        assertThat(t.getSuppressed()).hasSize(1);
        assertThat(log).containsExactly(
                "solicitud 7: error tras reservar el camión 1, se libera: rutas",
                "solicitud 7: no se pudo liberar el camión 1: flota");
    }

    @Test
    void sinCamionLanzaParaQueSqsReintente() {
        when(servicios.disponibles()).thenReturn(List.of());

        assertThatThrownBy(() -> service.procesar(msg, log::add)).isInstanceOf(SinCamionDisponibleException.class);
        verify(servicios, never()).crearHoja(any(), any(), any());
        assertThat(log).containsExactly("solicitud 7: sin camión disponible, se reintentará");
    }

    @Test
    void errorDespuesDeReservarLiberaElCamion() {
        when(servicios.disponibles()).thenReturn(List.of(new Servicios.CamionDisponible(1L, 3L)));
        when(servicios.reservar(1L)).thenReturn(true);
        when(servicios.crearHoja(eq(3L), eq(1L), anyString())).thenThrow(new IllegalStateException("rutas caído"));

        assertThatThrownBy(() -> service.procesar(msg, log::add)).isInstanceOf(IllegalStateException.class);
        verify(servicios).liberar(1L);
        verify(servicios, never()).marcarAsignada(any());
        assertThat(log).containsExactly("solicitud 7: error tras reservar el camión 1, se libera: rutas caído");
    }
}
