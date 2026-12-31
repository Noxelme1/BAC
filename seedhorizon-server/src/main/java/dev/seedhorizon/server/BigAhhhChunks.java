package dev.seedhorizon.server;

import java.nio.ByteBuffer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Tells the mod BigAhhhChunks in the game of each player the seed of the world, which is all it needs to show the distance. Others are sent nothing. */
public final class BigAhhhChunks extends JavaPlugin implements Listener {
	private static final String CHANNEL = "seedhorizon:seed";

	@Override public void onEnable() {
		saveDefaultConfig();
		getServer().getMessenger().registerOutgoingPluginChannel(this, CHANNEL);
		getServer().getPluginManager().registerEvents(this, this);
		// After a reload the players are there already.
		for (var p : getServer().getOnlinePlayers()) tell(p);
	}

	/** The game of a player says so itself once it has the mod. */
	@EventHandler(priority = EventPriority.MONITOR) public void on(PlayerRegisterChannelEvent e) {
		if (e.getChannel().equals(CHANNEL)) tell(e.getPlayer());
	}

	/** Some servers hear of it before the player is there. */
	@EventHandler(priority = EventPriority.MONITOR) public void on(PlayerJoinEvent e) { tell(e.getPlayer()); }

	@EventHandler(priority = EventPriority.MONITOR) public void on(PlayerChangedWorldEvent e) { tell(e.getPlayer()); }

	private void tell(Player p) {
		var world = p.getWorld();
		if (!getConfig().getBoolean("tell-seed", true) || getConfig().getStringList("secret-worlds").contains(world.getName())) return;
		// The server itself drops this for games that have not asked for it. Nothing here waits or needs a certain thread, as Folia wants it.
		p.sendPluginMessage(this, CHANNEL, ByteBuffer.allocate(Long.BYTES).putLong(world.getSeed()).array());
	}
}
