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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Downloads, installs and removes packages. Knows nothing about Bukkit.
 *
 * Installed scripts live in {@code scriptsDir}. An untouched copy of every installed package is kept in
 * {@code packagesDir}, in the repository's own layout: it records what is installed and shows whether the
 * server owner has edited a script since.
 */
class PackageManager {

    /** An entry of the repository's index.json. */
    static class IndexEntry {
        String version = "";
        String name = "";
        @SerializedName("short")
        String summary = "";
        List<String> tags = List.of();
    }

    /** The parts of a package.json that SKPM uses. */
    static class PackageInfo {
        String version;
        String skript;
        String minServer;
        List<String> depends = List.of();
        Map<String, String> pluginDepends = Map.of();
    }

    record Download(String name, PackageInfo info, String json, String script) {
    }

    // A leading "-" is how Skript marks a script as disabled, so a name cannot start with one.
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_-]*");
    private static final Pattern VERSION = Pattern.compile("\\d+(\\.\\d+)*");
    private static final Pattern MINIMUM = Pattern.compile("(>=)?\\s*v?\\d.*");

    private final Gson gson = new Gson();
    private final HttpClient http;
    private final Path scriptsDir;
    private final Path packagesDir;
    private final String repoUrl;
    private final Duration timeout;

    PackageManager(Path scriptsDir, Path packagesDir, String repoUrl, Duration timeout) {
        this.scriptsDir = scriptsDir;
        this.packagesDir = packagesDir;
        this.repoUrl = repoUrl;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    // ---- Repository (blocking network calls) ----

    Map<String, IndexEntry> fetchIndex() throws IOException, InterruptedException {
        Map<String, IndexEntry> index = parse(get("/index.json"), new TypeToken<TreeMap<String, IndexEntry>>() {
        }, "index.json");
        index.keySet().removeIf(name -> !NAME.matcher(name).matches());
        return index;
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
        if (!index.containsKey(name)) {
            throw new IOException("Package '" + name + "' is not in the repository.");
        }
        String json = get("/packages/" + name + "/package.json");
        PackageInfo info = parseInfo(json, name);
        for (String dependency : info.depends) {
            if (!isInstalled(dependency)) {
                download(dependency, index, result, seen);
            }
        }
        result.put(name, new Download(name, info, json, get("/packages/" + name + "/main.sk")));
    }

    private String get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(repoUrl + path)).timeout(timeout).build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode() + " from " + request.uri());
        }
        return response.body();
    }

    private PackageInfo parseInfo(String json, String name) throws IOException {
        PackageInfo info = parse(json, TypeToken.get(PackageInfo.class), name + "/package.json");
        if (info.version == null || info.depends == null || info.pluginDepends == null) {
            throw new IOException("Invalid " + name + "/package.json: incomplete");
        }
        return info;
    }

    private <T> T parse(String json, TypeToken<T> type, String file) throws IOException {
        try {
            T value = gson.fromJson(json, type.getType());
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
            String json = Files.readString(packagesDir.resolve(name).resolve("package.json"));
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

    boolean isDisabled(String name) {
        return Files.exists(scriptsDir.resolve("-" + name + ".sk"));
    }

    /** Installs or updates a package. Returns the backup of an edited script, or null if there was none. */
    Path install(Download download) throws IOException {
        String name = download.name();
        Path backup = backupIfEdited(name);
        Path packageDir = Files.createDirectories(packagesDir.resolve(name));
        Files.createDirectories(scriptsDir);
        Files.writeString(scriptFile(name), download.script());
        Files.writeString(packageDir.resolve("main.sk"), download.script());
        // Last, because this file is what marks the package as installed at this version.
        Files.writeString(packageDir.resolve("package.json"), download.json());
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
