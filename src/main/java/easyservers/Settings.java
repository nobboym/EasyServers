package easyservers;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** Loads a complete candidate configuration before any live commands change. */
record Settings(
        Map<String, Route> routes,
        Map<String, String> commands,
        List<Integer> levels,
        int pollSeconds,
        int pingTimeoutMs,
        int barMs,
        boolean barEnabled,
        boolean switchQueues,
        Properties text) {
    enum Mode {
        OFF,
        FULL,
        ALWAYS
    }

    record Route(
            String id,
            String label,
            List<String> aliases,
            String permission,
            Mode mode,
            boolean priority,
            int capacity,
            boolean waitOffline,
            int maxSize,
            int timeoutSeconds,
            int intervalMs,
            int firstDelayMs,
            int batchSize,
            int retrySeconds,
            int retries,
            boolean paused,
            String bar) {}

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9_-]{0,62}");
    private static final Set<String> RESERVED =
            Set.of(
                    "server",
                    "auth",
                    "authme",
                    "authmevelocity",
                    "login",
                    "log",
                    "l",
                    "register",
                    "reg",
                    "logout",
                    "unregister",
                    "changepassword",
                    "changepass",
                    "captcha",
                    "2fa",
                    "totp",
                    "queue",
                    "leavequeue",
                    "easyservers",
                    "leave",
                    "status",
                    "velocity",
                    "proxy",
                    "glist",
                    "send",
                    "end",
                    "stop",
                    "shutdown",
                    "kick",
                    "alert",
                    "find",
                    "lpv",
                    "luckperms",
                    "sonar");

    static Settings read(Path file) throws IOException {
        var p = new Properties();
        try (var embedded = Settings.class.getResourceAsStream("/config.properties")) {
            if (embedded == null) throw new IOException("Missing embedded config.properties");
            if (Files.notExists(file)) {
                Files.createDirectories(file.toAbsolutePath().getParent());
                Files.copy(embedded, file);
            } else {
                // Older local files inherit new options and messages without being rewritten.
                try (var input = new InputStreamReader(embedded, StandardCharsets.UTF_8)) {
                    p.load(input);
                }
            }
        }
        try (BufferedReader input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            input.mark(1);
            if (input.read() != '\uFEFF') input.reset();
            p.load(input);
        }

        var defaults = Policy.parse(p, "queue.", null);
        var routes = new LinkedHashMap<String, Route>();
        var commands = new LinkedHashMap<String, String>();
        for (String token : p.getProperty("servers", "smp,lobby").split(",", -1)) {
            String id = command(token, false);
            claim(commands, id, id);
            String key = "server." + id + ".";
            String label = p.getProperty(key + "name", id).strip();
            if (label.isEmpty()) throw new IllegalArgumentException(key + "name is empty");
            String permission = p.getProperty(key + "permission", "").strip();
            if (permission.chars().anyMatch(Character::isWhitespace)) {
                throw new IllegalArgumentException(key + "permission must be one permission node");
            }

            var aliases = new ArrayList<String>();
            String raw = p.getProperty(key + "aliases", "");
            if (!raw.isBlank()) {
                for (String alias : raw.split(",", -1)) {
                    String name = command(alias, true);
                    claim(commands, name, id);
                    aliases.add(name);
                }
            }

            var q = Policy.parse(p, key, defaults);
            String bar =
                    p.getProperty(
                            key + "actionbar",
                            p.getProperty(
                                    "actionbar.text",
                                    "&6{server} &8| &fPosition &6{position}&7/{size} &8| &f{state}"));
            routes.put(
                    id,
                    new Route(
                            id,
                            label,
                            List.copyOf(aliases),
                            permission,
                            q.mode,
                            q.priority,
                            q.capacity,
                            q.waitOffline,
                            q.maxSize,
                            q.timeoutSeconds,
                            q.intervalMs,
                            q.firstDelayMs,
                            q.batchSize,
                            q.retrySeconds,
                            q.retries,
                            q.paused,
                            bar));
        }

        var levels = new TreeSet<Integer>(Comparator.reverseOrder());
        String ranks = p.getProperty("queue.priority-levels", "100,50,10,1");
        for (String token : ranks.split(",", -1)) {
            int rank = number("queue.priority-levels", token, 1, Integer.MAX_VALUE);
            if (!levels.add(rank))
                throw new IllegalArgumentException("Repeated priority level " + rank);
        }
        return new Settings(
                Collections.unmodifiableMap(routes),
                Collections.unmodifiableMap(commands),
                List.copyOf(levels),
                number("queue.poll-seconds", p.getProperty("queue.poll-seconds", "4"), 1, 3600),
                number(
                        "queue.ping-timeout-ms",
                        p.getProperty("queue.ping-timeout-ms", "3000"),
                        100,
                        120000),
                number(
                        "actionbar.interval-ms",
                        p.getProperty("actionbar.interval-ms", "1000"),
                        100,
                        60000),
                flag("actionbar.enabled", p.getProperty("actionbar.enabled", "true")),
                flag("queue.switch-queues", p.getProperty("queue.switch-queues", "true")),
                p);
    }

    private static String command(String input, boolean alias) {
        String name = input.strip().toLowerCase(Locale.ROOT);
        if (alias && name.startsWith("/")) name = name.substring(1);
        if (!NAME.matcher(name).matches() || RESERVED.contains(name)) {
            throw new IllegalArgumentException(
                    "Invalid or reserved " + (alias ? "alias " : "server ") + input);
        }
        return name;
    }

    private static void claim(Map<String, String> commands, String command, String server) {
        String previous = commands.putIfAbsent(command, server);
        if (previous != null) {
            throw new IllegalArgumentException(
                    "/" + command + " is assigned twice (" + previous + ", " + server + ")");
        }
    }

    private static int number(String key, String input, int min, int max) {
        try {
            int value = Integer.parseInt(input.strip());
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) {
            // Report the option and allowed range for both bad syntax and out-of-range values.
        }
        throw new IllegalArgumentException(key + " must be an integer from " + min + " to " + max);
    }

    private static boolean flag(String key, String input) {
        return choice(key, input, "TRUE", "FALSE");
    }

    private static boolean choice(String key, String input, String yes, String no) {
        if (yes.equalsIgnoreCase(input.strip())) return true;
        if (no.equalsIgnoreCase(input.strip())) return false;
        throw new IllegalArgumentException(key + " must be " + yes + " or " + no);
    }

    /** Validate global defaults even when every public server has its own override. */
    private record Policy(
            Mode mode,
            boolean priority,
            int capacity,
            boolean waitOffline,
            int maxSize,
            int timeoutSeconds,
            int intervalMs,
            int firstDelayMs,
            int batchSize,
            int retrySeconds,
            int retries,
            boolean paused) {
        private static final Policy DEFAULTS =
                new Policy(Mode.FULL, false, 0, true, 0, 0, 2000, 1000, 1, 5, 3, false);

        static Policy parse(Properties p, String key, Policy inherited) {
            Policy d = inherited == null ? DEFAULTS : inherited;
            Mode mode;
            try {
                mode =
                        Mode.valueOf(
                                p.getProperty(key + "mode", d.mode.name())
                                        .strip()
                                        .toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(key + "mode must be OFF, FULL or ALWAYS");
            }
            return new Policy(
                    mode,
                    choice(
                            key + "order",
                            p.getProperty(key + "order", d.priority ? "PRIORITY" : "FIFO"),
                            "PRIORITY",
                            "FIFO"),
                    integer(p, key + "capacity", d.capacity, -1, Integer.MAX_VALUE),
                    choice(
                            key + "offline",
                            p.getProperty(key + "offline", d.waitOffline ? "WAIT" : "REJECT"),
                            "WAIT",
                            "REJECT"),
                    integer(p, key + "max-size", d.maxSize, 0, Integer.MAX_VALUE),
                    integer(p, key + "timeout-seconds", d.timeoutSeconds, 0, 2_000_000),
                    integer(p, key + "interval-ms", d.intervalMs, 100, 3_600_000),
                    integer(p, key + "first-delay-ms", d.firstDelayMs, 0, 3_600_000),
                    integer(p, key + "batch-size", d.batchSize, 1, Integer.MAX_VALUE),
                    integer(p, key + "retry-seconds", d.retrySeconds, 1, 86_400),
                    integer(p, key + "retries", d.retries, 0, 1_000_000),
                    flag(
                            key + "paused",
                            p.getProperty(key + "paused", Boolean.toString(d.paused))));
        }

        private static int integer(Properties p, String key, int fallback, int min, int max) {
            String value = p.getProperty(key);
            return value == null ? fallback : number(key, value, min, max);
        }
    }
}
