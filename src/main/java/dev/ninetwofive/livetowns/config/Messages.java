package dev.ninetwofive.livetowns.config;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import org.jetbrains.annotations.NotNull;

/**
 * Immutable snapshot of {@code messages.yml} that renders MiniMessage strings into Adventure
 * {@link Component}s. Safe to use from any thread; a new instance is swapped in on reload.
 *
 * <p>Every message may use {@code <prefix>}. Message-specific placeholders are passed as
 * {@link TagResolver}s, typically {@link Placeholder#unparsed(String, String)} for player-supplied
 * text (prevents MiniMessage injection) and {@link Placeholder#component(String, net.kyori.adventure.text.ComponentLike)}
 * for pre-rendered parts. An empty message string disables that message: send methods do nothing
 * and {@link #render} returns {@link Component#empty()}.</p>
 */
public final class Messages {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final java.util.regex.Pattern LINE_BREAK = java.util.regex.Pattern.compile("<newline>|<br>");

    private final Map<MessageKey, String> raw;
    private final Map<String, String> tierNames;
    private final TagResolver prefixResolver;

    /**
     * @param raw       raw MiniMessage strings for every key; missing keys render as a visible
     *                  placeholder
     * @param tierNames upper-case tier id to raw MiniMessage display name
     */
    Messages(@NotNull Map<MessageKey, String> raw, @NotNull Map<String, String> tierNames) {
        EnumMap<MessageKey, String> copy = new EnumMap<>(MessageKey.class);
        copy.putAll(raw);
        this.raw = copy;
        this.tierNames = Map.copyOf(tierNames);
        Component prefix = MINI_MESSAGE.deserialize(copy.getOrDefault(MessageKey.PREFIX, ""));
        this.prefixResolver = TagResolver.resolver("prefix", Tag.selfClosingInserting(prefix));
    }

    /**
     * @return the shared MiniMessage instance used for rendering
     */
    public static @NotNull MiniMessage miniMessage() {
        return MINI_MESSAGE;
    }

    /**
     * @param key a message key
     * @return the raw MiniMessage string, or an empty string if disabled
     */
    public @NotNull String raw(@NotNull MessageKey key) {
        return raw.getOrDefault(Objects.requireNonNull(key, "key"), missing(key));
    }

    /**
     * @param key a message key
     * @return {@code false} if the message was set to an empty string
     */
    public boolean isEnabled(@NotNull MessageKey key) {
        return !raw(key).isEmpty();
    }

    /**
     * Renders a message.
     *
     * @param key          the message
     * @param placeholders message-specific placeholders
     * @return the rendered component; {@link Component#empty()} if the message is disabled
     */
    public @NotNull Component render(@NotNull MessageKey key, @NotNull TagResolver... placeholders) {
        String text = raw(key);
        if (text.isEmpty()) {
            return Component.empty();
        }
        return deserialize(text, placeholders);
    }

    /**
     * Renders arbitrary MiniMessage text with the {@code <prefix>} tag available, for strings that
     * come from other configuration files (culture definitions, building names).
     *
     * @param miniMessage  MiniMessage text
     * @param placeholders placeholders
     * @return the rendered component
     */
    public @NotNull Component deserialize(@NotNull String miniMessage, @NotNull TagResolver... placeholders) {
        TagResolver resolver = placeholders.length == 0
                ? prefixResolver
                : TagResolver.builder().resolver(prefixResolver).resolvers(placeholders).build();
        return MINI_MESSAGE.deserialize(miniMessage, resolver);
    }

    /**
     * Renders a message as separate lines, for item lore. Lines are separated by {@code <newline>}
     * or {@code <br>} in the raw text. A disabled message yields no lines.
     *
     * @param key          the message
     * @param placeholders message-specific placeholders
     * @return one component per line
     */
    public @NotNull java.util.List<Component> renderLines(@NotNull MessageKey key, @NotNull TagResolver... placeholders) {
        String text = raw(key);
        if (text.isEmpty()) {
            return java.util.List.of();
        }
        java.util.List<Component> lines = new java.util.ArrayList<>();
        for (String line : LINE_BREAK.split(text, -1)) {
            lines.add(deserialize(line, placeholders));
        }
        return lines;
    }

    /**
     * @param tierId a reputation tier id
     * @return the configured display name, or the id in title case if none is configured
     */
    public @NotNull Component tierName(@NotNull String tierId) {
        String id = tierId.toUpperCase(Locale.ROOT);
        String configured = tierNames.get(id);
        if (configured != null && !configured.isEmpty()) {
            return MINI_MESSAGE.deserialize(configured);
        }
        String lower = id.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Component.text(lower.isEmpty() ? id : Character.toUpperCase(lower.charAt(0)) + lower.substring(1));
    }

    /**
     * @param tierId a reputation tier id
     * @return a {@code <tier>} placeholder rendering the tier's display name
     */
    public @NotNull TagResolver tierPlaceholder(@NotNull String tierId) {
        return Placeholder.component("tier", tierName(tierId));
    }

    /**
     * Sends a chat message. Does nothing if the message is disabled.
     *
     * @param audience     recipient(s)
     * @param key          the message
     * @param placeholders message-specific placeholders
     */
    public void send(@NotNull Audience audience, @NotNull MessageKey key, @NotNull TagResolver... placeholders) {
        if (isEnabled(key)) {
            audience.sendMessage(render(key, placeholders));
        }
    }

    /**
     * Sends an action-bar message. Does nothing if the message is disabled.
     *
     * @param audience     recipient(s)
     * @param key          the message
     * @param placeholders message-specific placeholders
     */
    public void actionBar(@NotNull Audience audience, @NotNull MessageKey key, @NotNull TagResolver... placeholders) {
        if (isEnabled(key)) {
            audience.sendActionBar(render(key, placeholders));
        }
    }

    /**
     * Shows a title. Nothing is shown if both title and subtitle are disabled.
     *
     * @param audience     recipient(s)
     * @param titleKey     the title message
     * @param subtitleKey  the subtitle message
     * @param fadeInTicks  fade-in duration in ticks
     * @param stayTicks    stay duration in ticks
     * @param fadeOutTicks fade-out duration in ticks
     * @param placeholders placeholders applied to both lines
     */
    public void title(@NotNull Audience audience, @NotNull MessageKey titleKey, @NotNull MessageKey subtitleKey,
                      int fadeInTicks, int stayTicks, int fadeOutTicks, @NotNull TagResolver... placeholders) {
        if (!isEnabled(titleKey) && !isEnabled(subtitleKey)) {
            return;
        }
        Title.Times times = Title.Times.times(ticks(fadeInTicks), ticks(stayTicks), ticks(fadeOutTicks));
        audience.showTitle(Title.title(render(titleKey, placeholders), render(subtitleKey, placeholders), times));
    }

    private static Duration ticks(int ticks) {
        return Duration.ofMillis(Math.max(0, ticks) * 50L);
    }

    private static String missing(MessageKey key) {
        return "<red>Missing message: " + key.path() + "</red>";
    }
}
