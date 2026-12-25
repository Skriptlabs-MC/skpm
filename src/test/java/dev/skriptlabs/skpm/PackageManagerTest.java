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
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
        packages = manager(null);
        files.put("/index.json", "{\"shop\":{\"version\":\"1.0\",\"short\":\"A shop\"},"
                + "\"economy\":{\"version\":\"1.0\"},\"../evil\":{\"version\":\"1.0\"}}");
        publish("economy", "1.0", "\"shop\"");
        publish("shop", "1.0", "\"economy\"");
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private PackageManager manager(PublicKey key) {
        return new PackageManager(scripts, dir, "http://127.0.0.1:" + server.getAddress().getPort(),
                Duration.ofSeconds(5), key);
    }

    private static String sha256(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes()));
    }

    private void publish(String name, String version, String depends) {
        files.put("/packages/" + name + "/package.json",
                "{\"version\":\"" + version + "\",\"depends\":[" + depends + "]}");
        files.put("/packages/" + name + "/main.sk", name + " " + version);
    }

    private void install(String name) throws Exception {
        for (Download download : packages.download(name, packages.fetchIndex().entries())) {
            packages.install(download);
        }
    }

    @Test
    void readsIndexAndDropsUnsafeNames() throws Exception {
        var index = packages.fetchIndex().entries();
        assertEquals(List.of("economy", "shop"), List.copyOf(index.keySet()));
        assertEquals("A shop", index.get("shop").summary);
    }

    @Test
    void installsDependenciesFirstEvenWhenCircular() throws Exception {
        var names = packages.download("shop", packages.fetchIndex().entries()).stream().map(Download::name).toList();
        assertEquals(List.of("economy", "shop"), names);

        install("shop");
        assertEquals("shop 1.0", Files.readString(scripts.resolve("shop.sk")));
        assertEquals(List.of("shop"), packages.dependents("economy"));
    }

    @Test
    void rejectsUnknownAndBrokenPackages() throws Exception {
        var index = packages.fetchIndex().entries();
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

    @Test
    void rejectsFilesThatDoNotMatchTheIndex() throws Exception {
        String json = files.get("/packages/economy/package.json");
        String entry = "{\"economy\":{\"version\":\"1.0\",\"sha256\":{\"package.json\":\"" + sha256(json)
                + "\",\"main.sk\":\"" + sha256("economy 1.0") + "\"}},\"shop\":{\"version\":\"1.0\"}}";
        files.put("/index.json", entry);
        files.put("/packages/economy/package.json", "{\"version\":\"1.0\"}");
        assertThrows(IOException.class, () -> install("economy"));

        files.put("/packages/economy/package.json", json);
        install("economy");
        files.put("/packages/economy/main.sk", "tampered");
        assertThrows(IOException.class, () -> install("economy"));
        assertEquals("economy 1.0", Files.readString(scripts.resolve("economy.sk")));
    }

    @Test
    void requiresValidSignatureWhenKeyIsSet() throws Exception {
        KeyPair keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        packages = manager(PackageManager.parsePublicKey(
                Base64.getEncoder().encodeToString(keys.getPublic().getEncoded())));
        assertThrows(IOException.class, () -> packages.fetchIndex().entries());

        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(keys.getPrivate());
        signer.update(files.get("/index.json").getBytes());
        files.put("/index.json.sig", Base64.getEncoder().encodeToString(signer.sign()) + "\n");
        var index = packages.fetchIndex().entries();
        // The index carries no hashes here, so the signature would say nothing about the files.
        assertThrows(IOException.class, () -> packages.download("economy", index));

        files.put("/index.json", files.get("/index.json").replace("A shop", "A sh0p"));
        assertThrows(IOException.class, () -> packages.fetchIndex().entries());
        assertThrows(GeneralSecurityException.class, () -> PackageManager.parsePublicKey("nonsense!"));
    }

    @Test
    void usesCacheOnlyWhenRepositoryIsUnreachable() throws Exception {
        publish("economy", "1.0", "");
        install("economy");
        packages.remove("economy");
        files.remove("/index.json");
        assertThrows(IOException.class, () -> packages.fetchIndex().entries(), "a 404 is an answer");

        server.stop(0);
        assertTrue(packages.fetchIndex().cached());
        install("economy");
        assertTrue(packages.isInstalled("economy"));
        assertThrows(IOException.class, () -> install("shop"), "never downloaded before");
    }

    @Test
    void findsConflicts() throws Exception {
        files.put("/packages/economy/main.sk", "command /pay <player>:\n    aliases: /p, give money\n");
        install("economy");
        publish("shop", "1.0", "\"economy\"");
        files.put("/packages/shop/main.sk", "Command P:\n");
        var index = packages.fetchIndex().entries();
        assertEquals(List.of("economy and shop both define /p"),
                packages.conflicts(packages.download("shop", index)));

        files.put("/packages/shop/main.sk", "# command /p:\n");
        assertEquals(List.of(), packages.conflicts(packages.download("shop", index)));
        files.put("/packages/shop/package.json", "{\"version\":\"1.0\",\"conflicts\":[\"economy\"]}");
        assertEquals(List.of("economy and shop cannot be used together"),
                packages.conflicts(packages.download("shop", index)));
        assertEquals(List.of(), packages.conflicts(packages.download("economy", index)), "not with itself");
    }

    @Test
    void recommendsByRareSharedTags() {
        Map<String, PackageManager.IndexEntry> index = new HashMap<>();
        Map.of("home", List.of("utility", "teleport"), "warp", List.of("utility", "teleport"),
                "motd", List.of("utility"), "pvp", List.of("combat")).forEach((name, tags) -> {
                    index.put(name, new PackageManager.IndexEntry());
                    index.get(name).tags = tags;
                });
        assertEquals(List.of("warp", "motd"), PackageManager.recommend(index, Set.of("home")));
    }

    @Test
    void listsOutdatedPackages() throws Exception {
        install("economy");
        files.put("/index.json", "{\"economy\":{\"version\":\"1.0.1\"}}");
        assertEquals(Map.of("economy", "1.0.1"), packages.outdated(packages.fetchIndex().entries()));
    }
}
