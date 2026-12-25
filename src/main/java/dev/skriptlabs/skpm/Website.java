package dev.skriptlabs.skpm;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/** Client for the optional SkriptLabs website API. All calls block. */
class Website {

    static class Stats {
        int downloads;
        int servers;
        Double rating;
        int reviews;
    }

    private final Gson gson = new Gson();
    private final HttpClient http;
    private final String url;
    private final Duration timeout;

    Website(String url, Duration timeout) {
        this.url = url;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    String packagePage(String name) {
        return url + "/packages/" + name;
    }

    Stats stats(String name) throws IOException, InterruptedException {
        HttpResponse<String> response = PackageManager.send(http, request("/api/v1/packages/" + name).build(),
                HttpResponse.BodyHandlers.ofString());
        Stats stats;
        try {
            stats = response.statusCode() == 200 ? gson.fromJson(response.body(), Stats.class) : null;
        } catch (JsonParseException e) {
            throw new IOException("Invalid answer from " + response.uri(), e);
        }
        if (stats == null) {
            throw new IOException("HTTP " + response.statusCode() + " from " + response.uri());
        }
        return stats;
    }

    void sendTelemetry(String id, String skpm, String skript, String server, Map<String, String> packages)
            throws IOException, InterruptedException {
        String body = gson.toJson(Map.of("id", id, "skpm", skpm, "skript", skript, "server", server,
                "packages", packages));
        HttpResponse<Void> response = PackageManager.send(http, request("/api/v1/telemetry")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.discarding());
        if (response.statusCode() != 204) {
            throw new IOException("HTTP " + response.statusCode() + " from " + response.uri());
        }
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(url + path)).timeout(timeout);
    }
}
