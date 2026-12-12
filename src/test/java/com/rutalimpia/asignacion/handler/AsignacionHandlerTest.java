package com.rutalimpia.asignacion.handler;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.LambdaLogger;
import com.amazonaws.services.lambda.runtime.events.SQSEvent;
import com.rutalimpia.asignacion.client.Servicios;
import com.rutalimpia.asignacion.service.AsignacionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AsignacionHandlerTest {

    private static final String DIRECCION = "Pasaje Los Alerces 123";

    private final Servicios servicios = mock(Servicios.class);
    private final Context context = mock(Context.class);
    private final LambdaLogger logger = mock(LambdaLogger.class);
    private final AsignacionHandler handler = new AsignacionHandler(new AsignacionService(servicios));

    @BeforeEach
    void contexto() {
        when(context.getLogger()).thenReturn(logger);
    }

    private static SQSEvent evento(String cuerpo, String intento) {
        SQSEvent.SQSMessage m = new SQSEvent.SQSMessage();
        m.setMessageId("msg-1");
        m.setBody(cuerpo);
        m.setAttributes(Map.of("ApproximateReceiveCount", intento));
        SQSEvent evento = new SQSEvent();
        evento.setRecords(List.of(m));
        return evento;
    }

    private List<String> lineas() {
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(logger, atLeastOnce()).log(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void registraSolicitudFolioEIntentoSinLaDireccion() {
        when(servicios.estadoSolicitud(7L)).thenReturn("PENDIENTE");
        when(servicios.disponibles()).thenReturn(List.of(new Servicios.CamionDisponible(1L, 3L)));
        when(servicios.reservar(1L)).thenReturn(true);
        when(servicios.crearHoja(eq(3L), eq(1L), anyString())).thenReturn(10L);

        handler.handleRequest(evento("{\"solicitudId\":7,\"folio\":\"RL-ABC\",\"direccion\":\"" + DIRECCION
                + "\",\"tipoResiduo\":\"VIDRIO\"}", "2"), context);

        assertThat(lineas()).containsExactly(
                "recibida: solicitudId=7, folio=RL-ABC, ApproximateReceiveCount=2",
                "solicitud 7: asignada: camión 1, conductor 3, hoja 10");
        assertThat(lineas()).noneMatch(l -> l.contains(DIRECCION));
        verify(servicios).crearParada(10L, 7L, DIRECCION, "VIDRIO");
    }

    @Test
    void mensajeInvalidoSeRegistraSinElCuerpo() {
        String cuerpo = "{\"direccion\":\"" + DIRECCION + "\", esto no es JSON";

        assertThatThrownBy(() -> handler.handleRequest(evento(cuerpo, "3"), context))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Mensaje SQS inválido (messageId msg-1)")
                .satisfies(e -> assertThat(e.getCause().getMessage()).doesNotContain(DIRECCION));

        assertThat(lineas()).containsExactly("mensaje inválido: messageId=msg-1, ApproximateReceiveCount=3");
        verify(servicios, never()).estadoSolicitud(any());
    }
}
