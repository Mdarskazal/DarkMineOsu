package ru.darkmine.shared;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

public final class HttpClient {
    private final java.net.http.HttpClient client;
    private final Duration timeout;
    private final String secret;

    public HttpClient(Duration timeout, String secret) {
        this.client = java.net.http.HttpClient.newBuilder().connectTimeout(timeout).build();
        this.timeout = timeout;
        this.secret = secret == null ? "" : secret;
    }

    public String get(String url) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(timeout).GET();
        addSecret(builder);
        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        requireSuccess(response);
        return response.body();
    }

    public void postJson(String url, String body) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        addSecret(builder);
        requireSuccess(client.send(builder.build(), HttpResponse.BodyHandlers.ofString()));
    }

    private void addSecret(HttpRequest.Builder builder) {
        if (!secret.isBlank()) builder.header("X-DarkMine-Secret", secret);
    }

    private void requireSuccess(HttpResponse<String> response) throws IOException {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("HTTP " + response.statusCode() + ": " + Optional.ofNullable(response.body()).orElse(""));
        }
    }
}
