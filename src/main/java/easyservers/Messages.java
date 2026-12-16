package easyservers;

import com.velocitypowered.api.proxy.Player;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

final class Messages {
    private static final LegacyComponentSerializer COLORS =
            LegacyComponentSerializer.legacyAmpersand();

    static Component render(
            Settings cfg,
            Settings.Route route,
            String format,
            int pos,
            int size,
            String state,
            long waitSeconds) {
        String text =
                format.replace("{server}", route == null ? "" : route.label())
                        .replace("{command}", route == null ? "/queue" : "/" + route.id())
                        .replace("{position}", Integer.toString(pos))
                        .replace("{size}", Integer.toString(size))
                        .replace("{wait}", Long.toString(waitSeconds))
                        .replace("{state}", cfg.text().getProperty("state." + state, state));
        return COLORS.deserialize(text);
    }

    static void send(Player p, Settings cfg, Settings.Route route, String key) {
        send(p, cfg, route, key, 0, 0, "", 0);
    }

    static void send(
            Player p,
            Settings cfg,
            Settings.Route route,
            String key,
            int pos,
            int size,
            String state,
            long waitSeconds) {
        String text = cfg.text().getProperty(key, key);
        if (!text.isBlank() && p.isActive()) {
            p.sendMessage(
                    render(
                            cfg,
                            route,
                            cfg.text().getProperty("prefix", "") + text,
                            pos,
                            size,
                            state,
                            waitSeconds));
        }
    }

    private Messages() {}
}
