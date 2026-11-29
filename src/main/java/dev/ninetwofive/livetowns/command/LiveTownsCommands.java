package dev.ninetwofive.livetowns.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import dev.ninetwofive.livetowns.config.ConfigManager;
import dev.ninetwofive.livetowns.config.MessageKey;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * The Brigadier trees for {@code /village} and {@code /villageadmin}. Nodes a sender lacks the
 * permission for are hidden from them, so tab completion only offers what they can run.
 */
public final class LiveTownsCommands {

    /** Player permission for {@code /village}. */
    public static final String VILLAGE_PERMISSION = "livetowns.command.village";
    /** Admin permission for {@code /villageadmin}. */
    public static final String ADMIN_PERMISSION = "livetowns.command.villageadmin";
    /** Permissions of individual subcommands. */
    public static final String REPUTATION_PERMISSION = "livetowns.village.reputation";
    public static final String SPAWN_PERMISSION = "livetowns.admin.spawn";
    public static final String CONSTRUCTION_PERMISSION = "livetowns.admin.construction";
    public static final String RELOAD_PERMISSION = "livetowns.admin.reload";
    public static final String SAVE_PERMISSION = "livetowns.admin.save";
    public static final String TELEPORT_PERMISSION = "livetowns.admin.teleport";
    public static final String ADMIN_REPUTATION_PERMISSION = "livetowns.admin.reputation";

    private static final String VILLAGE = "village";

    private final CommandService service;
    private final ConfigManager config;

    /**
     * @param service the command actions
     * @param config  messages for player-only errors
     */
    public LiveTownsCommands(@NotNull CommandService service, @NotNull ConfigManager config) {
        this.service = Objects.requireNonNull(service, "service");
        this.config = Objects.requireNonNull(config, "config");
    }

    /**
     * Registers both commands.
     *
     * @param commands Paper's command registrar, from the {@code COMMANDS} lifecycle event
     */
    public void register(@NotNull Commands commands) {
        commands.register(villageTree(), "Village status, menus and your reputation", List.of());
        commands.register(adminTree(), "LiveTowns administration", List.of("va"));
    }

    // ------------------------------------------------------------------ /village

    /**
     * @return the {@code /village} tree
     */
    public @NotNull LiteralCommandNode<CommandSourceStack> villageTree() {
        return Commands.literal("village")
                .requires(source -> has(source, VILLAGE_PERMISSION))
                .executes(player(service::here))
                .then(Commands.literal("help").executes(sender(s -> service.help(s, false))))
                .then(Commands.literal("info")
                        .executes(player(service::here))
                        .then(villageArgument().executes(player((p, ctx) -> service.info(p, village(ctx))))))
                .then(Commands.literal("market").executes(player(service::market)))
                .then(Commands.literal("reputation")
                        .requires(source -> has(source, REPUTATION_PERMISSION))
                        .executes(player(p -> service.reputation(p, null)))
                        .then(villageArgument().executes(player((p, ctx) -> service.reputation(p, village(ctx))))))
                .then(Commands.literal("list")
                        .executes(sender(s -> service.list(s, 1)))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .executes(ctx -> run(ctx, s -> service.list(s,
                                        IntegerArgumentType.getInteger(ctx, "page"))))))
                .build();
    }

    // ------------------------------------------------------------------ /villageadmin

    /**
     * @return the {@code /villageadmin} tree
     */
    public @NotNull LiteralCommandNode<CommandSourceStack> adminTree() {
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("villageadmin")
                .requires(source -> has(source, ADMIN_PERMISSION))
                .executes(sender(s -> service.help(s, true)))
                .then(Commands.literal("help").executes(sender(s -> service.help(s, true))))
                .then(Commands.literal("version").executes(sender(service::version)));

        root.then(Commands.literal("found")
                .requires(source -> has(source, SPAWN_PERMISSION))
                .then(Commands.argument("culture", StringArgumentType.word())
                        .suggests(suggest(service::cultureIds))
                        .executes(player((p, ctx) -> service.found(p, StringArgumentType.getString(ctx, "culture"),
                                null)))
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(player((p, ctx) -> service.found(p,
                                        StringArgumentType.getString(ctx, "culture"),
                                        StringArgumentType.getString(ctx, "name")))))));

        root.then(Commands.literal("delete")
                .requires(source -> has(source, SPAWN_PERMISSION))
                .then(villageArgument()
                        .executes(ctx -> run(ctx, s -> service.delete(s, village(ctx), false)))
                        .then(Commands.literal("confirm")
                                .executes(ctx -> run(ctx, s -> service.delete(s, village(ctx), true))))));

        root.then(Commands.literal("rename")
                .requires(source -> has(source, SPAWN_PERMISSION))
                .then(villageArgument()
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(ctx -> run(ctx, s -> service.rename(s, village(ctx),
                                        StringArgumentType.getString(ctx, "name")))))));

        root.then(Commands.literal("resize")
                .requires(source -> has(source, SPAWN_PERMISSION))
                .then(villageArgument()
                        .then(Commands.argument("radius", IntegerArgumentType.integer(1))
                                .executes(ctx -> run(ctx, s -> service.resize(s, village(ctx),
                                        IntegerArgumentType.getInteger(ctx, "radius"), false)))
                                .then(Commands.literal("force")
                                        .executes(ctx -> run(ctx, s -> service.resize(s, village(ctx),
                                                IntegerArgumentType.getInteger(ctx, "radius"), true)))))));

        root.then(Commands.literal("tp")
                .requires(source -> has(source, TELEPORT_PERMISSION))
                .then(villageArgument().executes(player((p, ctx) -> service.teleport(p, village(ctx))))));

        root.then(Commands.literal("construction")
                .requires(source -> has(source, CONSTRUCTION_PERMISSION))
                .then(villageArgument()
                        .executes(ctx -> run(ctx, s -> service.construction(s, village(ctx), null)))
                        .then(Commands.literal("pause")
                                .executes(ctx -> run(ctx, s -> service.construction(s, village(ctx), true))))
                        .then(Commands.literal("resume")
                                .executes(ctx -> run(ctx, s -> service.construction(s, village(ctx), false))))));

        root.then(Commands.literal("reputation")
                .requires(source -> has(source, ADMIN_REPUTATION_PERMISSION))
                .then(villageArgument()
                        .then(Commands.argument("player", StringArgumentType.word())
                                .suggests(suggest(LiveTownsCommands::onlineNames))
                                .then(Commands.literal("set")
                                        .then(Commands.argument("amount", IntegerArgumentType.integer())
                                                .executes(ctx -> reputation(ctx, true))))
                                .then(Commands.literal("add")
                                        .then(Commands.argument("amount", IntegerArgumentType.integer())
                                                .executes(ctx -> reputation(ctx, false)))))));

        root.then(Commands.literal("save")
                .requires(source -> has(source, SAVE_PERMISSION))
                .executes(sender(service::save)));
        root.then(Commands.literal("reload")
                .requires(source -> has(source, RELOAD_PERMISSION))
                .executes(sender(service::reload)));
        return root.build();
    }

    // ------------------------------------------------------------------ helpers

    private int reputation(CommandContext<CommandSourceStack> ctx, boolean set) {
        return run(ctx, s -> service.setReputation(s, village(ctx), StringArgumentType.getString(ctx, "player"), set,
                IntegerArgumentType.getInteger(ctx, "amount")));
    }

    private com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String> villageArgument() {
        return Commands.argument(VILLAGE, StringArgumentType.string()).suggests(suggest(() ->
                service.villageNames().stream().map(LiveTownsCommands::quoteIfNeeded).toList()));
    }

    private static String village(CommandContext<CommandSourceStack> ctx) {
        return StringArgumentType.getString(ctx, VILLAGE);
    }

    /**
     * @param name a village name
     * @return the name as Brigadier's quotable string argument must be typed
     */
    static @NotNull String quoteIfNeeded(@NotNull String name) {
        for (int i = 0; i < name.length(); i++) {
            if (!StringReader.isAllowedInUnquotedString(name.charAt(i))) {
                return '"' + name.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
            }
        }
        return name;
    }

    /**
     * @param candidates everything that may be suggested
     * @param remaining  what the sender has typed so far
     * @return the candidates starting with it, ignoring case
     */
    static @NotNull List<String> filter(@NotNull Collection<String> candidates, @NotNull String remaining) {
        String typed = remaining.toLowerCase(Locale.ROOT);
        return candidates.stream().filter(c -> c.toLowerCase(Locale.ROOT).startsWith(typed)).toList();
    }

    private static List<String> onlineNames() {
        return Bukkit.getOnlinePlayers().stream().map(Player::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private static SuggestionProvider<CommandSourceStack> suggest(Supplier<List<String>> candidates) {
        return (CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) -> {
            for (String candidate : filter(candidates.get(), builder.getRemaining())) {
                builder.suggest(candidate);
            }
            return builder.buildFuture();
        };
    }

    private static boolean has(CommandSourceStack source, String permission) {
        return source.getSender().hasPermission(permission);
    }

    private interface PlayerAction {
        void run(Player player, CommandContext<CommandSourceStack> ctx);
    }

    private Command<CommandSourceStack> player(Consumer<Player> action) {
        return player((p, ctx) -> action.accept(p));
    }

    private Command<CommandSourceStack> player(PlayerAction action) {
        return ctx -> {
            if (!(ctx.getSource().getExecutor() instanceof Player player)) {
                config.messages().send(ctx.getSource().getSender(), MessageKey.GENERAL_PLAYER_ONLY);
                return 0;
            }
            action.run(player, ctx);
            return Command.SINGLE_SUCCESS;
        };
    }

    private Command<CommandSourceStack> sender(Consumer<CommandSender> action) {
        return ctx -> run(ctx, action);
    }

    private static int run(CommandContext<CommandSourceStack> ctx, Consumer<CommandSender> action) {
        action.accept(ctx.getSource().getSender());
        return Command.SINGLE_SUCCESS;
    }
}
