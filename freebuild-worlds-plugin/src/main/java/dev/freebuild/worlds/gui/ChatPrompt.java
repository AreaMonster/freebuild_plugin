package dev.freebuild.worlds.gui;

import dev.freebuild.worlds.util.Msg;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/** "Type the new name in chat" style input. The next chat message goes to the callback instead of chat. */
public final class ChatPrompt implements Listener {

    private record Pending(BiConsumer<Player, String> callback, long expires) {}

    private final Plugin plugin;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    public ChatPrompt(Plugin plugin) {
        this.plugin = plugin;
    }

    /** {@code callback} runs on the main thread; it receives null when the player typed "cancel". */
    public void ask(Player p, String question, BiConsumer<Player, String> callback) {
        p.closeInventory();
        pending.put(p.getUniqueId(), new Pending(callback, System.currentTimeMillis() + 60_000));
        p.sendMessage(Msg.parse("<prefix>" + question + " <dark_gray>(type <gray>cancel</gray> to stop, <gray>-</gray> to clear)"));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Pending pd = pending.remove(e.getPlayer().getUniqueId());
        if (pd == null || pd.expires() < System.currentTimeMillis()) return;
        e.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> pd.callback().accept(p, text.equalsIgnoreCase("cancel") ? null : text));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        pending.remove(e.getPlayer().getUniqueId());
    }
}
