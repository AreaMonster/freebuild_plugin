package dev.areasurvival.packunloader;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerResourcePackSendEvent;
import com.velocitypowered.api.event.player.configuration.PlayerEnterConfigurationEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import org.slf4j.Logger;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A Minecraft client keeps the resource packs of a server until it disconnects or is told to drop them.
 * Behind a proxy it never disconnects, so packs of one server stay loaded on all others. This removes
 * them on every server switch; the new server then sends its own packs as usual.
 */
public final class PackUnloader {

    private final Logger logger;
    /** Players who were offered a pack by a server since their packs were last removed. */
    private final Set<UUID> offered = ConcurrentHashMap.newKeySet();

    @Inject
    public PackUnloader(Logger logger) {
        this.logger = logger;
    }

    @Subscribe
    public void onStart(ProxyInitializeEvent e) {
        logger.info("Resource packs are removed when players switch servers (Minecraft 1.20.3 and newer).");
    }

    @Subscribe
    public void onPackSend(ServerResourcePackSendEvent e) {
        offered.add(e.getServerConnection().getPlayer().getUniqueId());
    }

    /**
     * Fired when the new server has accepted the player, and Velocity waits for it before it passes on
     * anything from that server. So the new server's packs always come after the removal.
     */
    @Subscribe
    public void onSwitch(PlayerEnterConfigurationEvent e) {
        Player p = e.player();
        // a server can also reconfigure its own players; they stay, so their packs stay too
        boolean sameServer = e.server() != null && p.getCurrentServer()
                .map(now -> now.getServerInfo().equals(e.server().getServerInfo())).orElse(false);
        if (sameServer || p.getProtocolVersion().lessThan(ProtocolVersion.MINECRAFT_1_20_3)) return;
        if (offered.remove(p.getUniqueId()) || !p.getAppliedResourcePacks().isEmpty()) p.clearResourcePacks();
    }

    @Subscribe
    public void onQuit(DisconnectEvent e) {
        offered.remove(e.getPlayer().getUniqueId());
    }
}
