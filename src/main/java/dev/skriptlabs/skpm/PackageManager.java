package dev.skriptlabs.skpm;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Downloads, installs and removes packages. Knows nothing about Bukkit.
 *
 * Installed scripts live in {@code scriptsDir}. An untouched copy of every installed package is kept in
 * {@code packagesDir}, in the repository's own layout: it records what is installed and shows whether the
 * server owner has edited a script since. Every verified download also goes to {@code cacheDir}, which stands in for
 * the repository while it is unreachable.
 */
class PackageManager {

    /** An entry of the repository's index.json. */
    static class IndexEntry {
        String version = "";
        String name = "";
        @SerializedName("short")
        String summary = "";
        List<String> tags = List.of();
        /** SHA-256 of the package's files. Missing in repositories that do not publish hashes. */
        Map<String, String> sha256 = Map.of();
    }

    /** The repository's catalog. {@code cached} is true when the repository could not be reached. */
    record Index(Map<String, IndexEntry> entries, boolean cached) {
    }

    /** The parts of a package.json that SKPM uses. */
    static class PackageInfo {
        String version;
        String description;
        String author;
        String license;
        String skript;
        String minServer;
        List<String> depends = List.of();
        List<String> conflicts = List.of();
        Map<String, String> pluginDepends = Map.of();
        Security security = new Security();
    }

    /** Result of the repository's own scan. */
    static class Security {
        String status;
        int risk;
    }

    record Download(String name, PackageInfo info, byte[] json, byte[] script) {
    }

    /** The repository did not answer, as opposed to answering that something does not exist. */
    static class UnreachableException extends IOException {
        UnreachableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    // A leading "-" is how Skript marks a script as disabled, so a name cannot start with one.
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_-]*");
    private static final Pattern VERSION = Pattern.compile("\\d+(\\.\\d+)*");
    private static final Pattern MINIMUM = Pattern.compile("(>=)?\\s*v?\\d.*");
    private static final Pattern COMMAND = Pattern.compile(
            "^(?:command\\s+/?([^\\s:<\\[]+)|\\s+aliases:\\s*(.+))", Pattern.MULTILINE | Pattern.CASE_INSENSITIVE);

    private final Gson gson = new Gson();
    private final HttpClient http;
    private final Path scriptsDir;
    private final Path packagesDir;
    private final Path cacheDir;
    private final String repoUrl;
    private final PublicKey publicKey;
    private final Duration timeout;

    /** Pass a null {@code publicKey} to accept an unsigned index. */
    PackageManager(Path scriptsDir, Path dataDir, String repoUrl, Duration timeout, PublicKey publicKey) {
        this.scriptsDir = scriptsDir;
        this.packagesDir = dataDir.resolve("packages");
        this.cacheDir = dataDir.resolve("cache");
        this.publicKey = publicKey;
        this.repoUrl = repoUrl;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    // ---- Repository (blocking network calls) ----

    Index fetchIndex() throws IOException, InterruptedException {
        byte[] json;
        byte[] signature;
        boolean cached = false;
        try {
            json = get("/index.json");
            signature = publicKey == null ? new byte[0] : get("/index.json.sig");
        } catch (UnreachableException e) {
            json = readCache("/index.json", e);
            signature = publicKey == null ? new byte[0] : readCache("/index.json.sig", e);
            cached = true;
        }
        if (publicKey != null) {
            verifySignature(json, signature);
        }
        Map<String, IndexEntry> entries = parse(json, new TypeToken<TreeMap<String, IndexEntry>>() {
        }, "index.json");
        entries.entrySet().removeIf(item -> !NAME.matcher(item.getKey()).matches() || item.getValue() == null
                || item.getValue().version == null || item.getValue().tags == null || item.getValue().sha256 == null);
        if (!cached) {
            writeCache("/index.json", json);
            writeCache("/index.json.sig", signature);
        }
        return new Index(entries, cached);
    }

    PackageInfo fetchInfo(String name, Map<String, IndexEntry> index) throws IOException, InterruptedException {
        return parseInfo(fetchFile(name, "package.json", index), name);
    }

    /** Downloads a package and every dependency that is not installed yet, dependencies first. */
    Collection<Download> download(String name, Map<String, IndexEntry> index)
            throws IOException, InterruptedException {
        Map<String, Download> result = new LinkedHashMap<>();
        download(name, index, result, new HashSet<>());
        return result.values();
    }

    private void download(String name, Map<String, IndexEntry> index, Map<String, Download> result, Set<String> seen)
            throws IOException, InterruptedException {
        if (!seen.add(name)) {
            return;
        }
        byte[] json = fetchFile(name, "package.json", index);
        PackageInfo info = parseInfo(json, name);
        for (String dependency : info.depends) {
            if (!isInstalled(dependency)) {
                download(dependency, index, result, seen);
            }
        }
        result.put(name, new Download(name, info, json, fetchFile(name, "main.sk", index)));
    }

    private byte[] fetchFile(String name, String file, Map<String, IndexEntry> index)
            throws IOException, InterruptedException {
        IndexEntry entry = index.get(name);
        if (entry == null) {
            throw new IOException("Package '" + name + "' is not in the repository.");
        }
        String expected = entry.sha256.get(file);
        if (expected == null && publicKey != null) {
            throw new IOException("The signed index has no hash for " + name + "/" + file + ".");
        }
        String path = "/packages/" + name + "/" + file;
        byte[] content;
        boolean cached = false;
        try {
            content = get(path);
        } catch (UnreachableException e) {
            content = readCache(path, e);
            cached = true;
        }
        if (expected != null && !expected.equalsIgnoreCase(sha256(content))) {
            throw new IOException(name + "/" + file + " does not match the index. If the package was updated just now,"
                    + " try again in a few minutes.");
        }
        if (!cached) {
            writeCache(path, content);
        }
        return content;
    }

    private byte[] get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(repoUrl + path)).timeout(timeout).build();
        HttpResponse<byte[]> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new UnreachableException("Cannot reach " + request.uri(), e);
        }
        if (response.statusCode() >= 500 || response.statusCode() == 429) {
            throw new UnreachableException("HTTP " + response.statusCode() + " from " + request.uri(), null);
        }
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode() + " from " + request.uri());
        }
        return response.body();
    }

    private byte[] readCache(String path, UnreachableException reason) throws IOException {
        Path file = cacheDir.resolve(path.substring(1));
        if (!Files.exists(file)) {
            throw reason;
        }
        return Files.readAllBytes(file);
    }

    private void writeCache(String path, byte[] content) throws IOException {
        Path file = cacheDir.resolve(path.substring(1));
        Files.createDirectories(file.getParent());
        // Moved into place, because a list command may read the cache while an update check writes it.
        Path temporary = Files.createTempFile(cacheDir, "download", ".tmp");
        Files.write(temporary, content);
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }

    static PublicKey parsePublicKey(String base64) throws GeneralSecurityException {
        try {
            return KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(base64.trim())));
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("not valid Base64", e);
        }
    }

    private void verifySignature(byte[] content, byte[] signature) throws IOException {
        boolean valid;
        try {
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update(content);
            valid = verifier.verify(Base64.getMimeDecoder().decode(signature));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            valid = false;
        }
        if (!valid) {
            throw new IOException("The repository index has no valid signature. If the repository was updated just now,"
                    + " try again in a few minutes.");
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // Every Java runtime has SHA-256.
        }
    }

    private PackageInfo parseInfo(byte[] json, String name) throws IOException {
        PackageInfo info = parse(json, TypeToken.get(PackageInfo.class), name + "/package.json");
        if (info.version == null || info.depends == null || info.conflicts == null || info.pluginDepends == null
                || info.security == null) {
            throw new IOException("Invalid " + name + "/package.json: incomplete");
        }
        return info;
    }

    private <T> T parse(byte[] json, TypeToken<T> type, String file) throws IOException {
        try {
            T value = gson.fromJson(new String(json, StandardCharsets.UTF_8), type.getType());
            if (value == null) {
                throw new IOException("Invalid " + file + ": empty");
            }
            return value;
        } catch (JsonParseException e) {
            throw new IOException("Invalid " + file + ": " + e.getMessage(), e);
        }
    }

    // ---- Installed packages ----

    boolean isInstalled(String name) {
        return NAME.matcher(name).matches() && Files.exists(packagesDir.resolve(name).resolve("package.json"));
    }

    Map<String, PackageInfo> installed() throws IOException {
        Map<String, PackageInfo> result = new TreeMap<>();
        if (!Files.isDirectory(packagesDir)) {
            return result;
        }
        List<String> names;
        try (Stream<Path> dirs = Files.list(packagesDir)) {
            names = dirs.map(dir -> dir.getFileName().toString()).filter(this::isInstalled).toList();
        }
        for (String name : names) {
            byte[] json = Files.readAllBytes(packagesDir.resolve(name).resolve("package.json"));
            result.put(name, parseInfo(json, name));
        }
        return result;
    }

    List<String> dependents(String name) throws IOException {
        List<String> result = new ArrayList<>();
        installed().forEach((other, info) -> {
            if (!other.equals(name) && info.depends.contains(name)) {
                result.add(other);
            }
        });
        return result;
    }

    /** Installed packages that the index has a newer version of, with that version. */
    Map<String, String> outdated(Map<String, IndexEntry> index) throws IOException {
        Map<String, String> result = new TreeMap<>();
        installed().forEach((name, info) -> {
            IndexEntry entry = index.get(name);
            if (entry != null && compareVersions(entry.version, info.version) > 0) {
                result.put(name, entry.version);
            }
        });
        return result;
    }

    /** Packages that cannot run next to each other: declared by an author, or defining the same command. */
    List<String> conflicts(Collection<Download> downloads) throws IOException {
        Map<String, PackageInfo> infos = installed();
        Map<String, Set<String>> commands = new TreeMap<>();
        for (String name : infos.keySet()) {
            commands.put(name, commands(Files.readAllBytes(packagesDir.resolve(name).resolve("main.sk"))));
        }
        for (Download download : downloads) {
            infos.put(download.name(), download.info());
            commands.put(download.name(), commands(download.script()));
        }
        Set<String> result = new TreeSet<>();
        for (Download download : downloads) {
            String name = download.name();
            for (String other : infos.keySet()) {
                if (other.equals(name)) {
                    continue;
                }
                // Ordered, so that two downloads that clash with each other are reported once.
                String pair = name.compareTo(other) < 0 ? name + " and " + other : other + " and " + name;
                if (download.info().conflicts.contains(other) || infos.get(other).conflicts.contains(name)) {
                    result.add(pair + " cannot be used together");
                }
                Set<String> shared = new TreeSet<>(commands.get(name));
                shared.retainAll(commands.get(other));
                if (!shared.isEmpty()) {
                    result.add(pair + " both define /" + String.join(", /", shared));
                }
            }
        }
        return List.copyOf(result);
    }

    /** Names and aliases of the commands a script defines, in lower case. */
    static Set<String> commands(byte[] script) {
        Set<String> result = new TreeSet<>();
        Matcher matcher = COMMAND.matcher(new String(script, StandardCharsets.UTF_8));
        while (matcher.find()) {
            String names = matcher.group(1) == null ? matcher.group(2) : matcher.group(1);
            for (String name : names.split(",| and | or ")) {
                result.add(name.trim().replaceFirst("^/", "").toLowerCase(Locale.ROOT));
            }
        }
        result.remove("");
        return result;
    }

    /**
     * Suggests up to five packages that share tags with the installed ones, best match first. A tag counts for more
     * the fewer packages have it, so a tag that everything has, such as "utility", hardly matters.
     */
    static List<String> recommend(Map<String, IndexEntry> index, Set<String> installed) {
        Map<String, Integer> usage = new HashMap<>();
        Set<String> wanted = new HashSet<>();
        index.forEach((name, entry) -> {
            Set<String> tags = new HashSet<>(entry.tags);
            tags.forEach(tag -> usage.merge(tag, 1, Integer::sum));
            if (installed.contains(name)) {
                wanted.addAll(tags);
            }
        });
        Map<String, Double> scores = new TreeMap<>();
        index.forEach((name, entry) -> {
            double score = new HashSet<>(entry.tags).stream().filter(wanted::contains)
                    .mapToDouble(tag -> 1.0 / usage.get(tag)).sum();
            if (score > 0 && !installed.contains(name)) {
                scores.put(name, score);
            }
        });
        return scores.keySet().stream()
                .sorted(Comparator.comparing(scores::get, Comparator.reverseOrder())).limit(5).toList();
    }

    boolean isDisabled(String name) {
        return Files.exists(scriptsDir.resolve("-" + name + ".sk"));
    }

    /** Installs or updates a package. Returns the backup of an edited script, or null if there was none. */
    Path install(Download download) throws IOException {
        String name = download.name();
        Path backup = backupIfEdited(name);
        Path packageDir = Files.createDirectories(packagesDir.resolve(name));
        Files.createDirectories(scriptsDir);
        Files.write(scriptFile(name), download.script());
        Files.write(packageDir.resolve("main.sk"), download.script());
        // Last, because this file is what marks the package as installed at this version.
        Files.write(packageDir.resolve("package.json"), download.json());
        return backup;
    }

    /** Deletes a package. Returns the backup of an edited script, or null if there was none. */
    Path remove(String name) throws IOException {
        Path backup = backupIfEdited(name);
        Files.deleteIfExists(scriptsDir.resolve(name + ".sk"));
        Files.deleteIfExists(scriptsDir.resolve("-" + name + ".sk"));
        Path packageDir = packagesDir.resolve(name);
        Files.deleteIfExists(packageDir.resolve("main.sk"));
        Files.deleteIfExists(packageDir.resolve("package.json"));
        Files.deleteIfExists(packageDir);
        return backup;
    }

    private Path scriptFile(String name) {
        return scriptsDir.resolve((isDisabled(name) ? "-" : "") + name + ".sk");
    }

    private Path backupIfEdited(String name) throws IOException {
        Path script = scriptFile(name);
        Path original = packagesDir.resolve(name).resolve("main.sk");
        if (!Files.exists(script) || (Files.exists(original) && Files.mismatch(script, original) == -1)) {
            return null;
        }
        // Skript only loads *.sk, so the backup stays inactive.
        return Files.copy(script, scriptsDir.resolve(name + ".sk.bak"), StandardCopyOption.REPLACE_EXISTING);
    }

    // ---- Versions ----

    /** Compares the numeric part of two versions, so "2.9" equals "2.9.0" and "1.7.3-b131" equals "1.7.3". */
    static int compareVersions(String a, String b) {
        int[] left = numbers(a);
        int[] right = numbers(b);
        for (int i = 0; i < Math.max(left.length, right.length); i++) {
            int order = Integer.compare(i < left.length ? left[i] : 0, i < right.length ? right[i] : 0);
            if (order != 0) {
                return order;
            }
        }
        return 0;
    }

    /** The repository format only defines minimum versions (">=1.2" or "1.2"). Anything else is never satisfied. */
    static boolean satisfies(String version, String constraint) {
        return MINIMUM.matcher(constraint.trim()).matches() && compareVersions(version, constraint) >= 0;
    }

    private static int[] numbers(String version) {
        Matcher matcher = VERSION.matcher(version);
        if (!matcher.find()) {
            return new int[0];
        }
        return Stream.of(matcher.group().split("\\.")).mapToInt(PackageManager::parsePart).toArray();
    }

    private static int parsePart(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return Integer.MAX_VALUE;
        }
    }
}
