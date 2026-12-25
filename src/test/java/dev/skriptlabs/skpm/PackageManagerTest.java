package dev.skriptlabs.skpm;

import com.sun.net.httpserver.HttpServer;
import dev.skriptlabs.skpm.PackageManager.Download;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PackageManagerTest {

    @TempDir
    Path dir;
    private final Map<String, String> files = new HashMap<>();
    private HttpServer server;
    private Path scripts;
    private PackageManager packages;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String body = files.get(exchange.getRequestURI().getPath());
            byte[] bytes = (body == null ? "missing" : body).getBytes();
            exchange.sendResponseHeaders(body == null ? 404 : 200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        scripts = dir.resolve("scripts");
        packages = new PackageManager(scripts, dir.resolve("packages"),
                "http://127.0.0.1:" + server.getAddress().getPort(), Duration.ofSeconds(5));
        files.put("/index.json", "{\"shop\":{\"version\":\"1.0\",\"short\":\"A shop\"},"
                + "\"economy\":{\"version\":\"1.0\"},\"../evil\":{\"version\":\"1.0\"}}");
        publish("economy", "1.0", "\"shop\"");
        publish("shop", "1.0", "\"economy\"");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private void publish(String name, String version, String depends) {
        files.put("/packages/" + name + "/package.json",
                "{\"version\":\"" + version + "\",\"depends\":[" + depends + "]}");
        files.put("/packages/" + name + "/main.sk", name + " " + version);
    }

    private void install(String name) throws Exception {
        for (Download download : packages.download(name, packages.fetchIndex())) {
            packages.install(download);
        }
    }

    @Test
    void readsIndexAndDropsUnsafeNames() throws Exception {
        var index = packages.fetchIndex();
        assertEquals(List.of("economy", "shop"), List.copyOf(index.keySet()));
        assertEquals("A shop", index.get("shop").summary);
    }

    @Test
    void installsDependenciesFirstEvenWhenCircular() throws Exception {
        var names = packages.download("shop", packages.fetchIndex()).stream().map(Download::name).toList();
        assertEquals(List.of("economy", "shop"), names);

        install("shop");
        assertEquals("shop 1.0", Files.readString(scripts.resolve("shop.sk")));
        assertEquals(List.of("shop"), packages.dependents("economy"));
    }

    @Test
    void rejectsUnknownAndBrokenPackages() throws Exception {
        var index = packages.fetchIndex();
        assertThrows(IOException.class, () -> packages.download("../evil", index));
        publish("shop", "1.0", "\"nope\"");
        assertThrows(IOException.class, () -> packages.download("shop", index));
        files.put("/packages/shop/package.json", "[not json");
        assertThrows(IOException.class, () -> packages.download("shop", index));
        assertFalse(packages.isInstalled(".."));
    }

    @Test
    void updateBacksUpOnlyEditedScripts() throws Exception {
        install("economy");
        publish("economy", "1.1", "");
        install("economy");
        assertFalse(Files.exists(scripts.resolve("economy.sk.bak")));
        assertEquals("1.1", packages.installed().get("economy").version);

        Files.writeString(scripts.resolve("economy.sk"), "my edit");
        install("economy");
        assertEquals("my edit", Files.readString(scripts.resolve("economy.sk.bak")));
        assertEquals("economy 1.1", Files.readString(scripts.resolve("economy.sk")));
    }

    @Test
    void updateKeepsDisabledScriptDisabled() throws Exception {
        install("economy");
        Files.move(scripts.resolve("economy.sk"), scripts.resolve("-economy.sk"));
        publish("economy", "1.1", "");
        install("economy");
        assertFalse(Files.exists(scripts.resolve("economy.sk")));
        assertEquals("economy 1.1", Files.readString(scripts.resolve("-economy.sk")));
    }

    @Test
    void removeDeletesEverything() throws Exception {
        install("economy");
        assertNull(packages.remove("economy"));
        assertFalse(packages.isInstalled("economy"));
        assertFalse(Files.exists(scripts.resolve("economy.sk")));
        assertFalse(Files.exists(dir.resolve("packages/economy")));
    }

    @Test
    void comparesVersions() {
        assertTrue(PackageManager.compareVersions("1.10", "1.9.9") > 0);
        assertEquals(0, PackageManager.compareVersions("2.9", "2.9.0"));
        assertTrue(PackageManager.satisfies("1.7.3-b131", ">=1.7.3"));
        assertTrue(PackageManager.satisfies("1.20.4-R0.1-SNAPSHOT", "1.20"));
        assertFalse(PackageManager.satisfies("2.6.4", ">=2.7"));
        assertFalse(PackageManager.satisfies("3.0", "<2.0"));
        assertFalse(PackageManager.satisfies("3.0", "latest"));
    }
}
