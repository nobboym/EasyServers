package easyservers;

import static easyservers.Messages.send;
import static easyservers.Settings.Mode;

import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.ConnectionRequestBuilder;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.PingOptions;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.proxy.server.ServerPing;

import net.kyori.adventure.text.Component;

import org.slf4j.Logger;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * One line per public backend. Access from events, scheduler and async completions is serialized.
 * Network operations use Velocity futures. No thread blocks on a ping or a transfer.
 */
final class Queues {
    private final ProxyServer proxy;
    private final Logger log;
    private Settings cfg;
    private final Map<String, Lane> lanes = new HashMap<>();
    private final Map<UUID, Entry> waiting = new HashMap<>();
    private final Map<UUID, Player> admitted = new HashMap<>();
    private boolean closed;
    private long nextBar;

    private static long now() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    static String name(RegisteredServer server) {
        return server.getServerInfo().getName().toLowerCase(Locale.ROOT);
    }

    private static String source(Player player) {
        return player.getCurrentServer().map(c -> name(c.getServer())).orElse("");
    }

    private static final class Entry {
        final Player player;
        final UUID id;
        final String from;
        final Lane lane;
        final long joined = now();
        long retryAt;
        int failures;
        boolean sending;
        boolean permit;

        Entry(Player p, String from, Lane lane) {
            player = p;
            id = p.getUniqueId();
            this.from = from;
            this.lane = lane;
        }
    }

    private record Reservation(Player player, long until) {}

    private static final class Lane {
        Settings.Route route;
        final WaitingLine<Entry> line = new WaitingLine<>();
        final Map<UUID, Reservation> reservations = new HashMap<>();
        boolean checked, online, pinging, paused;
        int onlineCount, advertised;
        long nextPoll, nextBatch;

        Lane(Settings.Route route) {
            this.route = route;
            paused = route.paused();
        }
    }

    Queues(ProxyServer proxy, Logger log) {
        this.proxy = proxy;
        this.log = log;
    }

    synchronized void configure(Settings config) {
        cfg = config;
        for (String id : new HashSet<>(lanes.keySet())) {
            if (!cfg.routes().containsKey(id)) {
                Lane lane = lanes.remove(id);
                for (Entry e : lane.line.snapshot()) remove(e, "cancelled");
            }
        }
        for (var route : cfg.routes().values()) {
            Lane lane = lanes.computeIfAbsent(route.id(), ignored -> new Lane(route));
            lane.route = route;
            lane.paused = route.paused();
            lane.nextPoll = 0;
            lane.nextBatch = 0;
            lane.line.reprioritize(e -> priority(e.player, route));
        }
        nextBar = 0;
    }

    private int priority(Player p, Settings.Route r) {
        if (r.priority()) {
            for (int level : cfg.levels()) {
                if (p.hasPermission("easyservers.priority." + r.id() + "." + level)
                        || p.hasPermission("easyservers.priority." + level)) return level;
            }
        }
        return 0;
    }

    private boolean permitted(Player p, Settings.Route route) {
        return route.permission().isBlank() || p.hasPermission(route.permission());
    }

    // Only an already-approved AuthMe transfer unlocks new commands on the login server.
    private boolean allowedOrigin(Player p, String from) {
        return from.equals("auth")
                ? admitted.get(p.getUniqueId()) == p
                        && proxy.getPluginManager().isLoaded("authmevelocity")
                : cfg.routes().containsKey(from);
    }

    synchronized void request(Player p, String id) {
        if (closed || cfg == null || !p.isActive()) return;
        var route = cfg.routes().get(id);
        if (route == null) {
            send(p, cfg, null, "unknown");
            return;
        }
        String from = source(p);
        if (!allowedOrigin(p, from)) {
            send(p, cfg, route, "login");
            return;
        }
        if (from.equals(id)) {
            send(p, cfg, route, "already");
            return;
        }
        if (!permitted(p, route)) {
            send(p, cfg, route, "denied");
            return;
        }
        Entry previous = waiting.get(p.getUniqueId());
        if (previous != null && previous.player == p && previous.lane.route.id().equals(id)) {
            show(previous, "status");
            return;
        }
        var target = proxy.getServer(id);
        if (target.isEmpty()) {
            send(p, cfg, route, "unavailable");
            return;
        }
        // The pre-connect listener below is shared by direct commands and AuthMe redirects.
        // Silent cancellation is intentional: it means the player joined a queue or was denied.
        p.createConnectionRequest(target.get())
                .connect()
                .whenComplete((result, error) -> {
                    if (error != null) send(p, cfg, route, "unavailable");
                    else
                        switch (result.getStatus()) {
                            case ALREADY_CONNECTED -> send(p, cfg, route, "already");
                            case CONNECTION_IN_PROGRESS -> send(p, cfg, route, "busy");
                            case SERVER_DISCONNECTED -> send(p, cfg, route, "unavailable");
                            default -> {}
                        }
                });
    }

    /** Called late. Never turn a denial into an allowance, or change the destination. */
    synchronized void before(ServerPreConnectEvent event) {
        if (closed || cfg == null || !event.getResult().isAllowed()) return;
        var target = event.getResult().getServer().orElse(null);
        if (target == null || !name(target).equals(name(event.getOriginalServer()))) return;
        Lane lane = lanes.get(name(target));
        if (lane == null) return;
        Player p = event.getPlayer();
        String from = source(p);
        if (from.isEmpty() || from.equals(lane.route.id())) return;
        UUID id = p.getUniqueId();
        Settings.Route r = lane.route;
        if (from.equals("auth")) {
            if (!proxy.getPluginManager().isLoaded("authmevelocity")) {
                deny(event, lane, "login");
                return;
            }
            admitted.put(id, p);
        }
        if (!allowedOrigin(p, from) || !permitted(p, r)) {
            deny(event, lane, "denied");
            return;
        }
        Entry existing = waiting.get(id);
        if (existing != null && existing.player != p) {
            remove(existing, null);
            existing = null;
        }
        if (existing != null && existing.lane == lane) {
            if (existing.permit && existing.sending && existing.from.equals(from)) {
                existing.permit = false; // one freshly checked transfer
                return;
            }
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
            show(existing, "status");
            return;
        }
        if (existing != null && (!cfg.switchQueues() || existing.sending)) {
            deny(event, lane, "busy");
            return;
        }
        boolean bypass = r.mode() == Mode.OFF || p.hasPermission("easyservers.bypass." + r.id());
        long clock = now();
        boolean direct =
                r.mode() == Mode.FULL
                        && !lane.paused
                        && lane.line.size() == 0
                        && lane.checked
                        && lane.online
                        && seats(lane, target) > 0;
        if (bypass || direct) {
            if (existing != null) remove(existing, null);
            if (r.mode() != Mode.OFF) lane.reservations.put(id, new Reservation(p, clock + 15000));
            return;
        }
        if (!r.waitOffline() && lane.checked && !lane.online) {
            deny(event, lane, "unavailable");
            return;
        }
        if (r.maxSize() > 0 && lane.line.size() >= r.maxSize()) {
            deny(event, lane, "queue-full");
            return;
        }
        event.setResult(ServerPreConnectEvent.ServerResult.denied());
        if (existing != null) remove(existing, null);
        Entry entry = new Entry(p, from, lane);
        lane.line.add(id, entry, priority(p, r));
        waiting.put(id, entry);
        show(entry, "queued");
        bar(entry, lane.line.position(id), clock);
    }

    private void deny(ServerPreConnectEvent e, Lane lane, String key) {
        e.setResult(ServerPreConnectEvent.ServerResult.denied());
        send(e.getPlayer(), cfg, lane.route, key);
    }

    private int seats(Lane lane, RegisteredServer target) {
        if (lane.route.mode() == Mode.OFF) return Integer.MAX_VALUE;
        if (!lane.checked || !lane.online) return 0;
        int cap = lane.route.capacity() == 0 ? lane.advertised : lane.route.capacity();
        return WaitingLine.seats(
                cap,
                lane.onlineCount,
                target.getPlayersConnected().size(),
                lane.reservations.size());
    }

    private String state(Entry e, long clock) {
        Lane l = e.lane;
        if (e.sending) return "sending";
        if (l.paused) return "paused";
        if (e.retryAt > clock) return "retry";
        if (!l.checked) return "checking";
        if (!l.online) return "offline";
        var target = proxy.getServer(l.route.id());
        if (target.isEmpty()) return "offline";
        return seats(l, target.get()) <= 0 ? "full" : "waiting";
    }

    private void show(Entry e, String key) {
        long clock = now();
        send(
                e.player,
                cfg,
                e.lane.route,
                key,
                e.lane.line.position(e.id),
                e.lane.line.size(),
                state(e, clock),
                (clock - e.joined) / 1000);
    }

    private void bar(Entry e, int position, long clock) {
        if (!cfg.barEnabled() || !e.player.isActive()) return;
        e.player.sendActionBar(
                Messages.render(
                        cfg,
                        e.lane.route,
                        e.lane.route.bar(),
                        position,
                        e.lane.line.size(),
                        state(e, clock),
                        (clock - e.joined) / 1000));
    }

    private void remove(Entry e, String message) {
        if (!waiting.remove(e.id, e)) return;
        if (message != null) show(e, message);
        e.lane.line.remove(e.id);
        if (cfg.barEnabled() && e.player.isActive()) e.player.sendActionBar(Component.empty());
    }

    synchronized void status(Player p, boolean leave) {
        if (cfg == null) return;
        Entry e = waiting.get(p.getUniqueId());
        if (e == null || e.player != p) {
            send(p, cfg, null, "not-queued");
            return;
        }
        if (!leave) show(e, "status");
        else if (e.sending) show(e, "busy");
        else remove(e, "left");
    }

    synchronized void departed(Player p) {
        UUID id = p.getUniqueId();
        admitted.remove(id, p);
        Entry e = waiting.get(id);
        if (e != null && e.player == p) remove(e, null);
        for (Lane lane : lanes.values()) {
            Reservation slot = lane.reservations.get(id);
            if (slot != null && slot.player == p) lane.reservations.remove(id);
        }
    }

    private synchronized void received(Lane lane, ServerPing info) {
        lane.pinging = false;
        lane.checked = true;
        lane.online = info != null;
        var players = info == null ? null : info.getPlayers().orElse(null);
        lane.onlineCount = players == null ? 0 : players.getOnline();
        lane.advertised = players == null ? 0 : players.getMax();
        if (players == null && lane.route.capacity() == 0) lane.online = false;
    }

    private void poll(Lane lane, RegisteredServer target, long clock) {
        if (lane.pinging || clock < lane.nextPoll || lane.route.mode() == Mode.OFF) return;
        lane.nextPoll = clock + cfg.pollSeconds() * 1000L;
        if (target == null) {
            received(lane, null);
            return;
        }
        lane.pinging = true;
        try {
            var options =
                    PingOptions.builder()
                            .timeout(cfg.pingTimeoutMs(), TimeUnit.MILLISECONDS)
                            .build();
            target.ping(options)
                    .orTimeout(cfg.pingTimeoutMs() + 500L, TimeUnit.MILLISECONDS)
                    .whenComplete((info, error) -> received(lane, error == null ? info : null));
        } catch (RuntimeException error) {
            received(lane, null);
            log.debug("Could not check {}", lane.route.id(), error);
        }
    }

    synchronized void tick() {
        if (closed || cfg == null) return;
        long clock = now();
        boolean update = clock >= nextBar;
        if (update) nextBar = clock + cfg.barMs();
        for (Lane lane : lanes.values()) {
            var r = lane.route;
            var target = proxy.getServer(r.id()).orElse(null);
            poll(lane, target, clock);
            lane.reservations
                    .values()
                    .removeIf(slot -> slot.until <= clock || !slot.player.isActive());
            if (lane.line.size() == 0) continue;
            for (Entry e : lane.line.snapshot()) {
                if (!e.player.isActive() || !e.from.equals(source(e.player))) remove(e, null);
                else if (!e.sending) {
                    if (!permitted(e.player, r) || !allowedOrigin(e.player, e.from))
                        remove(e, "denied");
                    else if (r.timeoutSeconds() > 0
                            && clock - e.joined >= r.timeoutSeconds() * 1000L) remove(e, "timeout");
                    else if (target == null
                            || (r.mode() != Mode.OFF
                                    && lane.checked
                                    && !lane.online
                                    && !r.waitOffline())) remove(e, "unavailable");
                }
            }
            if (target != null
                    && (!lane.paused || r.mode() == Mode.OFF)
                    && clock >= lane.nextBatch) {
                int available = Math.min(r.batchSize(), seats(lane, target));
                if (available > 0) {
                    for (Entry e : lane.line.snapshot()) {
                        if (e.sending) continue;
                        if (e.retryAt > clock
                                || (r.mode() == Mode.ALWAYS && clock - e.joined < r.firstDelayMs()))
                            break;
                        start(e, target, clock);
                        lane.nextBatch = clock + r.intervalMs();
                        if (--available <= 0) break;
                    }
                }
            }
            if (update && cfg.barEnabled()) {
                int pos = 0;
                for (Entry e : lane.line.snapshot()) bar(e, ++pos, clock);
            }
        }
    }

    private void start(Entry e, RegisteredServer target, long clock) {
        e.sending = e.permit = true;
        e.lane.reservations.put(e.id, new Reservation(e.player, clock + 30000));
        show(e, "connecting");
        try {
            e.player
                    .createConnectionRequest(target)
                    .connect()
                    .whenComplete((result, error) ->
                            finished(
                                    e,
                                    error == null && result != null ? result.getStatus() : null));
        } catch (RuntimeException failure) {
            finished(e, null);
        }
    }

    private synchronized void finished(Entry e, ConnectionRequestBuilder.Status result) {
        if (closed || waiting.get(e.id) != e) return;
        e.lane.reservations.remove(e.id);
        e.sending = e.permit = false;
        if (result == ConnectionRequestBuilder.Status.SUCCESS
                || result == ConnectionRequestBuilder.Status.ALREADY_CONNECTED
                || !e.player.isActive()) {
            remove(e, null);
        } else if (result == ConnectionRequestBuilder.Status.CONNECTION_CANCELLED) {
            remove(e, "cancelled");
        } else if (++e.failures > e.lane.route.retries()) {
            remove(e, "unavailable");
        } else {
            e.retryAt = now() + e.lane.route.retrySeconds() * 1000L;
            e.lane.nextPoll = 0;
            show(e, "retry");
        }
    }

    synchronized String manage(String id, Boolean paused) {
        Lane lane = lanes.get(id);
        if (lane == null) return "Unknown public server";
        if (paused != null) lane.paused = paused;
        return id
                + " "
                + lane.route.mode()
                + " | "
                + lane.line.size()
                + " queued | "
                + (lane.paused ? "paused" : "running");
    }

    synchronized void shutdown() {
        closed = true;
        for (Entry e : List.copyOf(waiting.values())) remove(e, null);
        lanes.clear();
        admitted.clear();
    }
}
