package easyservers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class SettingsTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("queue-config-");
        Path file = dir.resolve("config.properties");
        try {
            var cfg = Settings.read(file);
            require(
                    cfg.commands().size() == 2
                            && cfg.routes().get("smp").mode() == Settings.Mode.FULL);
            require(cfg.routes().get("lobby").mode() == Settings.Mode.OFF);
            require(cfg.barEnabled() && cfg.routes().get("smp").bar().contains("{position}"));
            Files.writeString(file, "servers=smp,lobby\nalready=Custom message\n");
            var old = Settings.read(file);
            require(old.text().getProperty("already").equals("Custom message"));
            require(old.text().containsKey("queued"));
            Files.writeString(
                    file,
                    """
                    servers=smp,lobby
                    queue.order=PRIORITY
                    queue.priority-levels=5,1,25
                    server.smp.aliases=play, /Survival,one,two,three
                    server.smp.name=Survival
                    server.smp.mode=ALWAYS
                    server.smp.capacity=24
                    server.smp.offline=REJECT
                    server.smp.actionbar={server} {position}/{size}
                    server.lobby.order=FIFO
                    """);
            var custom = Settings.read(file);
            var smp = custom.routes().get("smp");
            require(
                    smp.aliases().size() == 5
                            && smp.aliases().stream()
                                    .allMatch(id -> custom.commands().get(id).equals("smp")));
            require(smp.priority() && !custom.routes().get("lobby").priority());
            require(custom.levels().equals(List.of(25, 5, 1)));
            require(
                    smp.capacity() == 24
                            && !smp.waitOffline()
                            && smp.mode() == Settings.Mode.ALWAYS);
            require(smp.bar().equals("{server} {position}/{size}"));
            for (String invalid :
                    List.of(
                            "servers=auth",
                            "server.smp.aliases=/server",
                            "server.smp.aliases=Lobby",
                            "server.smp.aliases=play,PLAY",
                            "server.smp.aliases=/login",
                            "queue.mode=unknown",
                            "queue.order=random",
                            "queue.capacity=-2",
                            "queue.batch-size=0",
                            "queue.retry-seconds=0",
                            "server.smp.interval-ms=1",
                            "queue.priority-levels=3,3",
                            "actionbar.enabled=maybe")) {
                Files.writeString(file, invalid);
                try {
                    Settings.read(file);
                    throw new AssertionError("Accepted " + invalid);
                } catch (IllegalArgumentException expected) {
                }
            }
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(dir);
        }
    }

    private static void require(boolean value) {
        if (!value) throw new AssertionError();
    }
}
