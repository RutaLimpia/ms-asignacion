package com.rutalimpia.asignacion.client;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// Servidor simulado del JDK: prueba el cliente HTTP real contra respuestas controladas.
class HttpServiciosTest {

    private HttpServer server;
    private volatile int statusReservar = 200;
    private volatile int statusLiberar = 200;
    private volatile String ultimaPeticion;

    @BeforeEach
    void iniciar() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", ex -> {
            String ruta = ex.getRequestURI().getPath();
            ultimaPeticion = ex.getRequestMethod() + " " + ruta;
            if (ruta.startsWith("/lento")) {
                esperar(6000);
            }
            if (ruta.endsWith("/reservar")) {
                responder(ex, statusReservar, "{}");
            } else if (ruta.endsWith("/liberar")) {
                responder(ex, statusLiberar, "{}");
            } else if (ruta.endsWith("/disponibles")) {
                responder(ex, 200, "[{\"id\":4,\"patente\":\"RL-0001\",\"capacidad\":2,\"conductorId\":2,"
                        + "\"disponible\":true,\"asignados\":1}]");
            } else if (ruta.endsWith("/estado")) {
                responder(ex, 200, "{\"estado\":\"ASIGNADA\"}");
            } else {
                responder(ex, 500, "{\"error\":\"roto\"}");
            }
        });
        server.start();
    }

    @AfterEach
    void detener() {
        server.stop(0);
    }

    private HttpServicios cliente(String prefijo) {
        String base = "http://localhost:" + server.getAddress().getPort() + prefijo;
        return new HttpServicios(base, base, base);
    }

    @Test
    void reservarDevuelveFalseCuandoFlotaResponde409() {
        statusReservar = 409;

        assertThat(cliente("").reservar(1L)).isFalse();
    }

    @Test
    void reservarDevuelveTrueCuandoFlotaResponde200() {
        statusReservar = 200;

        assertThat(cliente("").reservar(1L)).isTrue();
    }

    @Test
    void estadoSolicitudLeeElEstado() {
        assertThat(cliente("").estadoSolicitud(7L)).isEqualTo("ASIGNADA");
    }

    @Test
    void error500DelServicioSePropaga() {
        statusReservar = 500;

        assertThatThrownBy(() -> cliente("").reservar(1L)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void llamadaQueNoRespondeSeCortaPorTimeout() {
        assertThatThrownBy(() -> cliente("/lento").estadoSolicitud(7L))
                .isInstanceOf(IllegalStateException.class);
    }

    // Flota envía más campos (patente, capacidad, asignados...): la Lambda no debe fallar.
    @Test
    void disponiblesIgnoraLosCamposQueNoUsa() {
        assertThat(cliente("").disponibles())
                .containsExactly(new Servicios.CamionDisponible(4L, 2L));
    }

    @Test
    void liberarUsaPostLiberar() {
        cliente("").liberar(4L);

        assertThat(ultimaPeticion).isEqualTo("POST /v1/flota/camiones/4/liberar");
    }

    @Test
    void liberarSinNadaQueLiberarNoEsUnError() {
        statusLiberar = 409;

        assertThatCode(() -> cliente("").liberar(4L)).doesNotThrowAnyException();
    }

    @Test
    void errorAlLiberarSePropaga() {
        statusLiberar = 500;

        assertThatThrownBy(() -> cliente("").liberar(4L)).isInstanceOf(IllegalStateException.class);
    }

    private static void responder(com.sun.net.httpserver.HttpExchange ex, int status, String cuerpo)
            throws IOException {
        byte[] bytes = cuerpo.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }

    private static void esperar(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
