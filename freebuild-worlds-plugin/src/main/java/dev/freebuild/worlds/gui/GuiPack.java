package dev.freebuild.worlds.gui;

import dev.freebuild.worlds.FreebuildWorlds;
import dev.freebuild.worlds.util.Msg;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Optional resource pack for the menus: a background image per menu and a custom icon per button.
 * <p>
 * Menus are always built with vanilla items; buttons carry their icon name (see {@link Items#of}).
 * Only when a menu is opened for someone who has the pack loaded are the icons and the background
 * swapped in, so everybody else (pack declined, Bedrock, old clients) keeps the normal look.
 * Names, slots and background glyphs are listed in gui-registry.yml.
 */
public final class GuiPack implements Listener {

    public static final String PERMISSION = "freebuild.admin.guipack";
    private static final UUID PACK_ID = UUID.nameUUIDFromBytes("freebuild:gui-pack".getBytes(StandardCharsets.UTF_8));
    private static final net.kyori.adventure.key.Key FONT = net.kyori.adventure.key.Key.key("freebuild", "gui");
    /** Moves the cursor from the title position to the left window edge. */
    private static final String TO_EDGE = "";
    /** Moves it from behind a 176 px background back to the title position. */
    private static final String TO_TITLE = "";
    private static final long MAX_BYTES = 250L * 1024 * 1024;

    public record MenuInfo(String id, String glyph, int rows, String title, Map<Integer, String> slots) {}
    public record Icon(String id, String name, Material item) {}

    private static GuiPack instance;

    private final FreebuildWorlds plugin;
    private final Map<String, MenuInfo> menus = new LinkedHashMap<>();
    private final Map<String, Icon> icons = new LinkedHashMap<>();
    private final Set<UUID> loaded = ConcurrentHashMap.newKeySet();
    private final Set<UUID> testers = ConcurrentHashMap.newKeySet();

    private boolean enabled, required;
    private String url, prompt, titleColor;
    private int minProtocol;
    private Set<String> noBackground = Set.of(), noIcon = Set.of(), noTitle = Set.of();
    /** SHA-1 of the pack; null until it is known (then nothing is sent). */
    private volatile String sha1;
    private volatile String problem;
    private int generation;

    public GuiPack(FreebuildWorlds plugin) {
        this.plugin = plugin;
        readRegistry();
        instance = this;
        reload();
    }

    static GuiPack get() { return instance; }

    private void readRegistry() {
        YamlConfiguration y;
        try (InputStream in = plugin.getResource("gui-registry.yml")) {
            y = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Could not read gui-registry.yml: " + e);
            return;
        }
        ConfigurationSection groups = y.getConfigurationSection("icons");
        for (String g : groups.getKeys(false)) {
            ConfigurationSection group = groups.getConfigurationSection(g);
            for (String id : group.getKeys(false)) {
                Material m = Material.matchMaterial(group.getString(id + ".item", "PAPER"));
                icons.put(id, new Icon(id, group.getString(id + ".name", id), m == null ? Material.PAPER : m));
            }
        }
        ConfigurationSection ms = y.getConfigurationSection("menus");
        for (String id : ms.getKeys(false)) {
            ConfigurationSection m = ms.getConfigurationSection(id);
            Map<Integer, String> slots = new TreeMap<>();
            ConfigurationSection s = m.getConfigurationSection("slots");
            for (String k : s.getKeys(false)) {
                String[] range = k.split("-");
                int to = Integer.parseInt(range[range.length - 1]);
                for (int i = Integer.parseInt(range[0]); i <= to; i++) slots.put(i, s.getString(k));
            }
            menus.put(id, new MenuInfo(id, m.getString("char"), m.getInt("rows"), m.getString("title"), slots));
        }
    }

    public Map<String, MenuInfo> menus() { return menus; }
    public Map<String, Icon> icons() { return icons; }

    // ------------------------------------------------------------------ settings

    /** Reads the gui-pack section again and, if the pack changed, sends it to everyone online. */
    public void reload() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("gui-pack");
        if (c == null) c = new YamlConfiguration();
        enabled = c.getBoolean("enabled", false);
        required = c.getBoolean("required", false);
        url = c.getString("url", "").trim();
        prompt = c.getString("prompt", "<gray>Custom artwork for the <white>Freebuild</white> menus.");
        titleColor = c.getString("title-color", "").trim();
        minProtocol = c.getInt("min-client-protocol", 769);
        noBackground = set(c, "disabled-backgrounds");
        noIcon = set(c, "disabled-icons");
        noTitle = set(c, "hidden-titles");
        for (String s : noBackground) if (!menus.containsKey(s)) plugin.getLogger().warning("gui-pack: unknown menu " + s);
        for (String s : noTitle) if (!menus.containsKey(s)) plugin.getLogger().warning("gui-pack: unknown menu " + s);
        for (String s : noIcon) if (!icons.containsKey(s)) plugin.getLogger().warning("gui-pack: unknown icon " + s);

        String before = sha1;
        int gen = ++generation;
        sha1 = null;
        problem = null;
        if (!enabled) {
            for (Player p : Bukkit.getOnlinePlayers()) if (loaded.remove(p.getUniqueId())) p.removeResourcePacks(PACK_ID);
            loaded.clear();
            return;
        }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            problem = "no download link: set gui-pack.url in config.yml";
            plugin.getLogger().warning("gui-pack is enabled but has " + problem);
            return;
        }
        String given = c.getString("sha1", "").trim().toLowerCase(Locale.ROOT);
        if (given.matches("[0-9a-f]{40}")) {
            ready(given, before);
            return;
        }
        if (!given.isEmpty()) plugin.getLogger().warning("gui-pack.sha1 is not a SHA-1 (40 hex characters), working it out from the download.");
        String from = url;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String hash = null, error = null;
            try {
                hash = download(from);
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                error = "could not download the pack: " + e.getMessage();
            }
            String h = hash, err = error;
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (gen != generation) return; // reloaded again in the meantime
                if (h == null) {
                    problem = err;
                    plugin.getLogger().warning("gui-pack: " + err);
                } else {
                    ready(h, before);
                }
            });
        });
    }

    private static Set<String> set(ConfigurationSection c, String key) { return new HashSet<>(c.getStringList(key)); }

    private void ready(String hash, String before) {
        sha1 = hash;
        plugin.getLogger().info("GUI resource pack ready (sha1 " + hash + ").");
        boolean changed = !hash.equals(before);
        for (Player p : Bukkit.getOnlinePlayers()) if (changed || !loaded.contains(p.getUniqueId())) send(p);
    }

    /** Downloads the pack once to get its SHA-1, which clients use to notice a new version. */
    private static String download(String from) throws Exception {
        try (HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(15)).build()) {
            HttpResponse<InputStream> r = http.send(HttpRequest.newBuilder(URI.create(from)).timeout(Duration.ofSeconds(60)).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = r.body()) {
                if (r.statusCode() != 200) throw new IOException("the link answered with HTTP " + r.statusCode());
                MessageDigest md = MessageDigest.getInstance("SHA-1");
                byte[] buf = new byte[65536];
                long total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    // a zip starts with PK; anything else is usually a web page instead of a direct link
                    if (total == 0 && (n < 2 || buf[0] != 'P' || buf[1] != 'K')) throw new IOException("the link is not a direct link to a zip file");
                    md.update(buf, 0, n);
                    if ((total += n) > MAX_BYTES) throw new IOException("the file is larger than 250 MB");
                }
                if (total == 0) throw new IOException("the file is empty");
                return HexFormat.of().formatHex(md.digest());
            }
        }
    }

    // ------------------------------------------------------------------ players

    /** True if this player's client can show the pack: Java Edition, new enough. */
    private boolean eligible(Player p) {
        return !isBedrock(p) && protocol(p) >= minProtocol;
    }

    private static boolean isBedrock(Player p) {
        if (dev.freebuild.worlds.util.Skins.isBedrock(p.getUniqueId())) return true;
        Object yes = call("floodgate", "org.geysermc.floodgate.api.FloodgateApi", "getInstance", "isFloodgatePlayer", p.getUniqueId());
        return Boolean.TRUE.equals(yes);
    }

    /** The client's real protocol version, also behind ViaVersion. */
    private static int protocol(Player p) {
        Object v = call("ViaVersion", "com.viaversion.viaversion.api.Via", "getAPI", "getPlayerVersion", p.getUniqueId());
        return v instanceof Integer i && i > 0 ? i : p.getProtocolVersion();
    }

    /** {@code Type.getter().method(uuid)} of another plugin, null if it isn't there. */
    private static Object call(String pluginName, String type, String getter, String method, UUID arg) {
        var other = Bukkit.getPluginManager().getPlugin(pluginName);
        if (other == null || !other.isEnabled()) return null;
        try {
            Class<?> c = Class.forName(type, true, other.getClass().getClassLoader());
            Object api = c.getMethod(getter).invoke(null);
            return c.getMethod(getter).getReturnType().getMethod(method, UUID.class).invoke(api, arg);
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    private void send(Player p) {
        String hash = sha1;
        if (!enabled || hash == null || !eligible(p)) return;
        p.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                .packs(ResourcePackInfo.resourcePackInfo(PACK_ID, URI.create(url), hash))
                .prompt(Msg.parse(prompt)).required(required).replace(false).build());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) { send(e.getPlayer()); }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent e) {
        if (!PACK_ID.equals(e.getID())) return;
        switch (e.getStatus()) {
            case SUCCESSFULLY_LOADED -> loaded.add(e.getPlayer().getUniqueId());
            case ACCEPTED, DOWNLOADED -> { }
            default -> loaded.remove(e.getPlayer().getUniqueId());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        loaded.remove(e.getPlayer().getUniqueId());
        testers.remove(e.getPlayer().getUniqueId());
    }

    /** Artist mode: the player has the pack in their own resourcepacks folder. */
    public boolean toggleTest(Player p) {
        if (testers.remove(p.getUniqueId())) return false;
        testers.add(p.getUniqueId());
        return true;
    }

    public boolean testing(Player p) { return testers.contains(p.getUniqueId()); }

    boolean shows(Player p) {
        return testers.contains(p.getUniqueId()) || enabled && loaded.contains(p.getUniqueId());
    }

    public List<String> status() {
        List<String> out = new ArrayList<>();
        out.add("GUI pack: " + (enabled ? "on" : "off") + (required ? ", required" : ", optional") + ", link: " + (url.isEmpty() ? "none" : url));
        if (enabled) out.add(problem != null ? "Problem: " + problem : sha1 == null ? "Checking the download..." : "Ready, sha1 " + sha1);
        int bedrock = 0, old = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (isBedrock(p)) bedrock++;
            else if (protocol(p) < minProtocol) old++;
        }
        out.add("Online: " + Bukkit.getOnlinePlayers().size() + ", with the pack: " + loaded.size() + ", Bedrock: " + bedrock
                + ", client too old: " + old + ", in test mode: " + testers.size());
        out.add("Artwork slots: " + menus.size() + " menus, " + icons.size() + " icons");
        return out;
    }

    // ------------------------------------------------------------------ the look

    private boolean hasBackground(String menu) { return menus.containsKey(menu) && !noBackground.contains(menu); }

    /** The window title with the menu's background image behind it. */
    Component title(String menu, Component title) {
        if (!hasBackground(menu)) return title;
        Component bg = Component.text(TO_EDGE + menus.get(menu).glyph() + TO_TITLE, NamedTextColor.WHITE).font(FONT);
        if (noTitle.contains(menu)) return bg;
        TextColor color = titleColor.isEmpty() ? null : titleColor.startsWith("#") ? TextColor.fromHexString(titleColor)
                : NamedTextColor.NAMES.value(titleColor.toLowerCase(Locale.ROOT));
        if (color != null) title = Component.text(PlainTextComponentSerializer.plainText().serialize(title), color);
        return Component.text().append(bg).append(title).build();
    }

    /** The custom version of a button, or the item itself if it has no icon in the pack. */
    ItemStack dress(String menu, ItemStack it) {
        if (it == null || !it.hasItemMeta()) return it;
        String id = it.getItemMeta().getPersistentDataContainer().get(Items.ICON, PersistentDataType.STRING);
        if (id == null || !icons.containsKey(id) || noIcon.contains(id)) return it;
        if (id.equals("filler") && !hasBackground(menu)) return it; // no artwork behind it
        ItemStack copy = it.clone();
        ItemMeta meta = copy.getItemMeta();
        meta.setItemModel(new NamespacedKey("freebuild", "gui/" + id));
        copy.setItemMeta(meta);
        return copy;
    }

    // ------------------------------------------------------------------ previews for the artist

    /** Opens a menu with its background and the first icon of every slot; the buttons do nothing. */
    public void preview(Player p, MenuInfo info) {
        Menu m = new Menu(info.id(), info.rows(), Msg.item("<dark_gray><title>", "title", info.title()));
        info.slots().forEach((slot, what) -> {
            String id = what.split("\\|")[0];
            if (id.equals("@head")) m.head(plugin, slot, Items.of(Material.PLAYER_HEAD, "<white>Player head", "<gray>Slot " + slot), p.getUniqueId(), p.getName());
            else if (id.equals("filler")) m.set(slot, Items.bar());
            else if (icons.containsKey(id)) m.set(slot, Items.of(id, icons.get(id).item(), "<white><bold>" + icons.get(id).name(),
                    "<gray>Slot " + slot, "<dark_gray>" + what.replace("|", " / ")));
        });
        m.open(p, true);
    }

    /** Every icon, 45 per page. */
    public void iconSheet(Player p, int page) {
        List<Icon> all = new ArrayList<>(icons.values());
        int pages = (all.size() + 44) / 45, pg = Math.floorMod(page, pages);
        Menu m = new Menu("icons", 6, Msg.item("<dark_gray>Icons <gray>(" + (pg + 1) + "/" + pages + ")"));
        for (int i = 0; i < 45 && pg * 45 + i < all.size(); i++) {
            Icon ic = all.get(pg * 45 + i);
            m.set(i, Items.of(ic.id(), ic.item(), "<white><bold>" + ic.name(), "<gray>" + ic.id() + ".png"));
        }
        m.set(45, Items.of("page_previous", Material.ARROW, "<yellow>« Previous page"), (pl, c) -> iconSheet(pl, pg - 1));
        m.set(53, Items.of("page_next", Material.ARROW, "<yellow>Next page »"), (pl, c) -> iconSheet(pl, pg + 1));
        m.open(p, true);
    }
}
