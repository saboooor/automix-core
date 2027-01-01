// SPDX-License-Identifier: GPL-3.0-only
package app.voidhack.extension.applemusic.sing;

import ca.saboor.discs.audio.mix.VocalModel;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

/** Downloads are possible only in the explicit administrator-run installer. */
final class WorkerFiles {
    private record Asset(String name, String url, long size, String digest) {}
    private static final Asset RUNTIME = new Asset("onnxruntime.jar",
            "https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime/1.32.0/onnxruntime-1.32.0.jar",
            55_729_095, "5f14563a52ac9dd5166c18b18ce837fd7589d4834e76e4e552c7b053d4b0538c");
    private static final Asset MODEL = new Asset(VocalModel.FILE, VocalModel.URL, VocalModel.MODEL_BYTES, VocalModel.SHA256);

    static void verify(Path directory) throws Exception {
        for (Asset asset : new Asset[]{RUNTIME, MODEL}) {
            if (!matches(directory.resolve(asset.name), asset))
                throw new IOException("Missing or invalid " + asset.name + ". Run the stem installer again.");
        }
    }

    static void install(Path jar, Path directory) throws Exception {
        Files.createDirectories(directory);
        for (Asset asset : new Asset[]{RUNTIME, MODEL}) {
            Path destination = directory.resolve(asset.name);
            if (matches(destination, asset)) continue;
            Path file = Files.createTempFile(directory, "download-", ".part");
            try {
                System.out.println("Downloading " + asset.name);
                fetch(asset, file);
                if (!matches(file, asset)) throw new IOException("Checksum failed for " + asset.name);
                replace(file, destination);
            } finally {
                Files.deleteIfExists(file);
            }
        }
        Path worker = directory.resolve("worker.jar");
        if (!Files.exists(worker) || !Files.isSameFile(jar, worker)) {
            Path copy = Files.createTempFile(directory, "worker-", ".part");
            try {
                Files.copy(jar, copy, StandardCopyOption.REPLACE_EXISTING);
                replace(copy, worker);
            } finally {
                Files.deleteIfExists(copy);
            }
        }
        System.out.println("AutoMix stem worker ready in " + directory);
        System.out.println("Uses Microsoft ONNX Runtime and UVR-MDX-NET 3 by Ultimate Vocal Remover, Anjok07 and aufr33.");
    }

    private static void replace(Path temp, Path destination) throws IOException {
        try {
            Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void fetch(Asset asset, Path file) throws Exception {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
        URI uri = URI.create(asset.url);
        for (int i = 0; i < 6; ++i) {
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null)
                throw new IOException("Invalid HTTPS redirect");
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(5)).build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                if (response.statusCode() >= 300 && response.statusCode() < 400) {
                    uri = uri.resolve(response.headers().firstValue("location").orElseThrow());
                    continue;
                }
                if (response.statusCode() != 200) throw new IOException("Download failed with HTTP " + response.statusCode());
                try (OutputStream out = Files.newOutputStream(file)) {
                    byte[] buffer = new byte[65536];
                    long bytes = 0;
                    for (int n; (n = in.read(buffer)) >= 0;) {
                        bytes += n;
                        if (bytes > asset.size) throw new IOException("Oversized " + asset.name);
                        out.write(buffer, 0, n);
                    }
                }
                return;
            }
        }
        throw new IOException("Too many redirects");
    }

    private static boolean matches(Path file, Asset asset) throws Exception {
        if (!Files.isRegularFile(file) || Files.size(file) != asset.size) return false;
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) >= 0;) digest.update(buffer, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest()).equals(asset.digest);
    }
}
