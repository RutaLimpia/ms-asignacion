package com.rutalimpia.asignacion.client;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

// Llamadas HTTP por red privada a Flota, Rutas y Solicitudes (sin token: no pasan por el gateway).
public class HttpServicios implements Servicios {

    // Sin timeouts, una llamada colgada bloquea la Lambda hasta su límite de 29 s.
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final String flotaUrl;
    private final String rutasUrl;
    private final String solicitudesUrl;

    public HttpServicios(String flotaUrl, String rutasUrl, String solicitudesUrl) {
        this.flotaUrl = flotaUrl;
        this.rutasUrl = rutasUrl;
        this.solicitudesUrl = solicitudesUrl;
    }

    @Override
    public List<CamionDisponible> disponibles() {
        try {
            HttpResponse<String> r = enviar("GET", flotaUrl + "/v1/flota/camiones/disponibles", null);
            return json.readValue(r.body(), new TypeReference<List<CamionDisponible>>() {});
        } catch (IOException e) {
            throw new IllegalStateException("Error leyendo flota", e);
        }
    }

    @Override
    public boolean reservar(Long camionId) {
        // 200: reservado. 409: ya no estaba disponible.
        return enviar("POST", flotaUrl + "/v1/flota/camiones/" + camionId + "/reservar", null).statusCode() == 200;
    }

    @Override
    public void liberar(Long camionId) {
        // 200: capacidad devuelta. 409: no había nada que liberar.
        enviar("POST", flotaUrl + "/v1/flota/camiones/" + camionId + "/liberar", null);
    }

    @Override
    public Long crearHoja(Long conductorId, Long camionId, String fecha) {
        HttpResponse<String> r = enviar("POST", rutasUrl + "/v1/rutas/hojas",
                Map.of("conductorId", conductorId, "camionId", camionId, "fecha", fecha));
        try {
            return json.readTree(r.body()).get("id").asLong();
        } catch (IOException e) {
            throw new IllegalStateException("Respuesta inválida de rutas", e);
        }
    }

    @Override
    public void crearParada(Long hojaId, Long solicitudId, String direccion, String tipoResiduo) {
        enviar("POST", rutasUrl + "/v1/rutas/paradas", Map.of(
                "hojaRutaId", hojaId,
                "solicitudId", solicitudId,
                "direccion", direccion == null ? "" : direccion,
                "tipoResiduo", tipoResiduo == null ? "" : tipoResiduo));
    }

    @Override
    public void marcarAsignada(Long solicitudId) {
        enviar("PUT", solicitudesUrl + "/v1/solicitudes/" + solicitudId + "/estado", Map.of("estado", "ASIGNADA"));
    }

    @Override
    public String estadoSolicitud(Long solicitudId) {
        HttpResponse<String> r = enviar("GET", solicitudesUrl + "/v1/solicitudes/" + solicitudId + "/estado", null);
        try {
            return json.readTree(r.body()).get("estado").asText();
        } catch (IOException e) {
            throw new IllegalStateException("Respuesta inválida de solicitudes", e);
        }
    }

    private HttpResponse<String> enviar(String metodo, String url, Object cuerpo) {
        try {
            HttpRequest.BodyPublisher pub = cuerpo == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(cuerpo));
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .method(metodo, pub)
                    .build();
            HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (r.statusCode() >= 400 && r.statusCode() != 409) {
                throw new IllegalStateException(metodo + " " + url + " respondió " + r.statusCode());
            }
            return r;
        } catch (IOException e) {
            throw new IllegalStateException("Error llamando " + url, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrumpido llamando " + url, e);
        }
    }
}
