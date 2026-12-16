package easyservers;

import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.command.PlayerAvailableCommandsEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyReloadEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ConsoleCommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

@Plugin(
        id = "easyservers",
        name = "EasyServers",
        version = "1.1.0",
        description = "Server switching and priority queues for Velocity",
        authors = {"nob_boy"})
public final class EasyServers {
    private final ProxyServer proxy;
    private final Logger log;
    private final Path file;
    private final Queues queues;
    private final List<CommandMeta> owned = new ArrayList<>();
    private volatile Settings settings;

    @Inject
    public EasyServers(ProxyServer proxy, Logger log, @DataDirectory Path directory) {
        this.proxy = proxy;
        this.log = log;
        this.file = directory.resolve("config.properties");
        this.queues = new Queues(proxy, log);
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void start(ProxyInitializeEvent event) {
        configure();
        proxy.getScheduler()
                .buildTask(
                        this,
                        () -> {
                            try {
                                queues.tick();
                            } catch (RuntimeException error) {
                                log.error("Queue update failed", error);
                            }
                        })
                .repeat(100, TimeUnit.MILLISECONDS)
                .schedule();
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void reload(ProxyReloadEvent event) {
        configure();
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void before(ServerPreConnectEvent event) {
        queues.before(event);
    }

    @Subscribe
    public void connected(ServerPostConnectEvent event) {
        queues.departed(event.getPlayer());
    }

    @Subscribe
    public void disconnected(DisconnectEvent event) {
        queues.departed(event.getPlayer());
    }

    @Subscribe
    public void stop(ProxyShutdownEvent event) {
        queues.shutdown();
    }

    private static boolean removed(String name) {
        return name.substring(name.lastIndexOf(':') + 1).equalsIgnoreCase("server");
    }

    private void register(
            CommandManager manager, String name, SimpleCommand handler, String... aliases) {
        var meta = manager.metaBuilder(name).aliases(aliases).plugin(this).build();
        manager.register(meta, handler);
        owned.add(meta);
    }

    private synchronized String configure() {
        var manager = proxy.getCommandManager();
        var builtin = manager.getCommandMeta("server");
        if (builtin != null) manager.unregister(builtin);
        for (String alias : List.copyOf(manager.getAliases())) {
            if (removed(alias)) manager.unregister(alias);
        }

        final Settings next;
        try {
            next = Settings.read(file);
            var proposed = new ArrayList<>(next.commands().keySet());
            proposed.addAll(List.of("queue", "leavequeue", "easyservers"));
            for (String name : proposed) {
                if (manager.hasCommand(name) && !owned.contains(manager.getCommandMeta(name))) {
                    throw new IllegalArgumentException("Another proxy plugin owns /" + name);
                }
            }
        } catch (IOException | IllegalArgumentException error) {
            log.error("Keeping previous commands and queues. Check {}.", file, error);
            return "Reload failed. " + error.getMessage();
        }
        for (CommandMeta meta : owned) {
            for (String alias : meta.getAliases()) {
                if (manager.getCommandMeta(alias) == meta) manager.unregister(alias);
            }
        }
        owned.clear();
        settings = next;
        queues.configure(next);
        for (var route : next.routes().values()) {
            register(
                    manager,
                    route.id(),
                    invocation -> {
                        if (!(invocation.source() instanceof Player p)) return;
                        if (invocation.arguments().length > 0)
                            Messages.send(p, settings, route, "usage");
                        else queues.request(p, route.id());
                    },
                    route.aliases().toArray(String[]::new));
        }
        register(manager, "queue", new PlayerQueue());
        register(
                manager,
                "leavequeue",
                invocation -> {
                    if (invocation.source() instanceof Player p) queues.status(p, true);
                });
        register(manager, "easyservers", new Admin());
        log.info(
                "Direct commands {}. /server registered = {}",
                next.commands().keySet(),
                manager.hasCommand("server"));
        return "EasyServers reloaded. " + next.routes().size() + " public destinations.";
    }

    // Also cover commands advertised by a backend, including namespaced aliases.
    @Subscribe(priority = Short.MIN_VALUE)
    public void hide(PlayerAvailableCommandsEvent event) {
        var root = event.getRootNode();
        var names =
                root.getChildren().stream()
                        .map(n -> n.getName())
                        .filter(EasyServers::removed)
                        .toList();
        names.forEach(root::removeChildByName);
    }

    @Subscribe(priority = Short.MIN_VALUE)
    public void preventForwarding(CommandExecuteEvent event) {
        if (isServerCommand(event.getCommand())
                || event.getResult()
                        .getCommand()
                        .filter(EasyServers::isServerCommand)
                        .isPresent()) {
            event.setResult(CommandExecuteEvent.CommandResult.denied());
        }
    }

    static boolean isServerCommand(String command) {
        String line = command.stripLeading();
        int start = 0;
        while (start < line.length() && line.charAt(start) == '/') start++;
        int end = start;
        while (end < line.length() && !Character.isWhitespace(line.charAt(end))) end++;
        return removed(line.substring(start, end));
    }

    private final class PlayerQueue implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            if (!(invocation.source() instanceof Player player)) return;
            String[] args = invocation.arguments();
            String name = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
            if (args.length > 1) Messages.send(player, settings, null, "unknown");
            else if (name.equals("leave") || name.equals("status"))
                queues.status(player, name.equals("leave"));
            else {
                String id = settings.commands().get(name);
                if (id == null) Messages.send(player, settings, null, "unknown");
                else queues.request(player, id);
            }
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            var names = new ArrayList<>(settings.commands().keySet());
            names.addAll(List.of("leave", "status"));
            String[] args = invocation.arguments();
            String part = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return args.length > 1
                    ? List.of()
                    : names.stream().filter(s -> s.startsWith(part)).toList();
        }
    }

    private final class Admin implements SimpleCommand {
        @Override
        public boolean hasPermission(Invocation invocation) {
            return invocation.source() instanceof ConsoleCommandSource
                    || invocation.source().hasPermission("easyservers.admin");
        }

        @Override
        public void execute(Invocation invocation) {
            if (!hasPermission(invocation)) return;
            String[] args = invocation.arguments();
            String op = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
            if (op.equals("reload") && args.length == 1) {
                invocation.source().sendPlainMessage(configure());
            } else if (op.equals("status") && args.length <= 1) {
                for (String id : settings.routes().keySet()) {
                    invocation.source().sendPlainMessage(queues.manage(id, null));
                }
            } else if (args.length == 2 && List.of("pause", "resume", "status").contains(op)) {
                String id = settings.commands().get(args[1].toLowerCase(Locale.ROOT));
                invocation
                        .source()
                        .sendPlainMessage(
                                queues.manage(id, op.equals("status") ? null : op.equals("pause")));
            } else {
                invocation
                        .source()
                        .sendPlainMessage(
                                "/easyservers reload | status [server] | pause <server> | resume <server>");
            }
        }
    }
}
