package dev.freebuild.worlds.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** messages.yml (MiniMessage). Placeholders are passed as alternating name/value pairs. */
public final class Msg {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static YamlConfiguration messages = new YamlConfiguration();
    private static YamlConfiguration defaults = new YamlConfiguration();

    private Msg() {}

    public static void load(JavaPlugin plugin) {
        File f = new File(plugin.getDataFolder(), "messages.yml");
        if (!f.exists()) plugin.saveResource("messages.yml", false);
        messages = YamlConfiguration.loadConfiguration(f);
        var in = plugin.getResource("messages.yml");
        if (in != null) {
            defaults = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    public static String raw(String key) {
        String s = messages.getString(key);
        if (s == null) s = defaults.getString(key);
        return s == null ? "<red>missing message: " + key : s;
    }

    public static Component get(String key, String... placeholders) {
        return parse(raw(key), placeholders);
    }

    public static Component parse(String mini, String... placeholders) {
        List<TagResolver> rs = new ArrayList<>();
        rs.add(Placeholder.parsed("prefix", messages.getString("prefix", defaults.getString("prefix", ""))));
        for (int i = 0; i + 1 < placeholders.length; i += 2) {
            rs.add(Placeholder.unparsed(placeholders[i], placeholders[i + 1] == null ? "" : placeholders[i + 1]));
        }
        return MM.deserialize(mini, TagResolver.resolver(rs));
    }

    /** For item names/lore: no default italics. */
    public static Component item(String mini, String... placeholders) {
        return parse(mini, placeholders).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** Escapes player-provided text (names) for embedding into MiniMessage strings. */
    public static String esc(String s) {
        return s == null ? "" : MM.escapeTags(s);
    }

    public static void send(CommandSender to, String key, String... placeholders) {
        to.sendMessage(get(key, placeholders));
    }
}
