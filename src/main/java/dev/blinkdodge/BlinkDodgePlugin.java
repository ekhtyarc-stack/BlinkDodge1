package dev.blinkdodge;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.TabExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * When a player hits (or shoots) a protected player, the hit is cancelled and the protected
 * player blinks to a random safe spot around the attacker, facing them. Gojo style.
 */
public final class BlinkDodgePlugin extends JavaPlugin implements Listener, TabExecutor {

    private static final Set<Material> BAD_BODY = Set.of(
            Material.FIRE, Material.SOUL_FIRE, Material.COBWEB, Material.SWEET_BERRY_BUSH,
            Material.POWDER_SNOW, Material.WITHER_ROSE);
    private static final Set<Material> BAD_FLOOR = Set.of(
            Material.MAGMA_BLOCK, Material.CACTUS, Material.CAMPFIRE, Material.SOUL_CAMPFIRE);

    private volatile UUID target;       // the player who blinks (chosen with /target)
    private volatile String targetName;
    private volatile boolean enabled;   // /target on, /target off
    private final Map<UUID, Long> lastBlink = new ConcurrentHashMap<>();
    private final Random random = new Random();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        PluginCommand cmd = getCommand("target");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
    }

    // ------------------------------------------------------------- the dodge

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = attackerOf(event.getDamager());
        if (attacker == null || attacker.getUniqueId().equals(victim.getUniqueId())) return;
        if (!isProtected(victim)) return;

        event.setCancelled(true); // the hit never lands

        long now = System.currentTimeMillis();
        Long last = lastBlink.get(victim.getUniqueId());
        if (last != null && now - last < getConfig().getLong("cooldown-ms", 300)) return;
        if (!victim.getWorld().equals(attacker.getWorld())) return;

        Location spot = findSpot(attacker.getLocation());
        if (spot == null) return; // nowhere safe to land: just stay put

        lastBlink.put(victim.getUniqueId(), now);
        blink(victim, attacker, spot);
    }

    private void blink(Player victim, Player attacker, Location spot) {
        boolean effects = getConfig().getBoolean("effects", true);
        if (effects) puff(victim.getLocation());
        blinkSound(victim.getLocation());

        // Face the attacker from the new spot.
        Location eye = spot.clone().add(0, victim.getEyeHeight(), 0);
        Vector look = attacker.getEyeLocation().toVector().subtract(eye.toVector());
        spot.setDirection(look);

        victim.setFallDistance(0f);
        victim.teleport(spot);
        victim.setVelocity(new Vector(0, 0, 0));

        if (effects) puff(spot);
    }

    private void puff(Location at) {
        World world = at.getWorld();
        world.spawnParticle(Particle.PORTAL, at.clone().add(0, 1, 0), 40, 0.3, 0.6, 0.3, 0.2);
    }

    /** The teleport sound: heard by everyone on the server (or only nearby, per config). */
    private void blinkSound(Location at) {
        float volume = (float) getConfig().getDouble("sound-volume", 1.0);
        Sound sound = Sound.sound(Key.key("minecraft:entity.enderman.teleport"),
                Sound.Source.MASTER, volume, 1.2f);
        if (getConfig().getBoolean("sound-for-everyone", true)) {
            getServer().playSound(sound); // plays for every player, wherever they are
        } else {
            at.getWorld().playSound(sound, at.getX(), at.getY(), at.getZ());
        }
    }

    private static Player attackerOf(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) return p;
        return null;
    }

    // ------------------------------------------------------------ choosing a spot

    /** A random safe standing spot around the centre, roughly "distance" blocks away. */
    private Location findSpot(Location center) {
        World world = center.getWorld();
        double distance = getConfig().getDouble("distance", 4.0);
        double variation = getConfig().getDouble("variation", 0.5);
        int[] offsets = {0, 1, -1, 2, -2, 3, -3};

        for (int attempt = 0; attempt < 30; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double d = Math.max(1.5, distance + (random.nextDouble() * 2 - 1) * variation);
            double x = center.getX() + Math.cos(angle) * d;
            double z = center.getZ() + Math.sin(angle) * d;
            if (!world.getWorldBorder().isInside(new Location(world, x, center.getY(), z))) continue;

            int bx = (int) Math.floor(x);
            int bz = (int) Math.floor(z);
            for (int dy : offsets) {
                int y = center.getBlockY() + dy;
                if (standable(world, bx, y, bz)) {
                    return new Location(world, bx + 0.5, y, bz + 0.5);
                }
            }
        }
        return null;
    }

    private boolean standable(World world, int x, int y, int z) {
        if (y <= world.getMinHeight() + 1 || y >= world.getMaxHeight() - 2) return false;
        Block feet = world.getBlockAt(x, y, z);
        Block head = world.getBlockAt(x, y + 1, z);
        Block floor = world.getBlockAt(x, y - 1, z);
        return bodyFree(feet) && bodyFree(head)
                && floor.getType().isSolid() && !BAD_FLOOR.contains(floor.getType());
    }

    private boolean bodyFree(Block block) {
        return block.isPassable() && !block.isLiquid() && !BAD_BODY.contains(block.getType());
    }

    // ------------------------------------------------------------ who is protected

    private boolean isProtected(Player player) {
        return enabled && target != null && target.equals(player.getUniqueId());
    }

    // ------------------------------------------------------------ /target

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            say(sender, "Target: " + (targetName == null ? "nobody" : targetName)
                    + " | BlinkDodge is " + (enabled ? "ON" : "OFF"), NamedTextColor.AQUA);
            say(sender, "Use /target <player>, then /target on. /target off stops it.", NamedTextColor.GRAY);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "on" -> {
                if (target == null) {
                    if (sender instanceof Player self) {
                        target = self.getUniqueId();
                        targetName = self.getName();
                        say(sender, "No target was chosen, so it's set to you.", NamedTextColor.GRAY);
                    } else {
                        say(sender, "Choose a player first: /target <player>", NamedTextColor.RED);
                        return true;
                    }
                }
                enabled = true;
                say(sender, "ON. " + targetName + " now blinks away from anyone who hits them.", NamedTextColor.GREEN);
            }
            case "off" -> {
                enabled = false;
                say(sender, "OFF. Hits land normally.", NamedTextColor.YELLOW);
            }
            case "clear" -> {
                enabled = false;
                target = null;
                targetName = null;
                say(sender, "Target cleared and BlinkDodge turned off.", NamedTextColor.YELLOW);
            }
            default -> {
                Player chosen = getServer().getPlayerExact(args[0]);
                if (chosen == null) {
                    say(sender, "That player isn't online.", NamedTextColor.RED);
                    return true;
                }
                target = chosen.getUniqueId();
                targetName = chosen.getName();
                say(sender, "Target set to " + targetName + ". Run /target on to start it"
                        + (enabled ? " (it is already ON)." : "."), NamedTextColor.GREEN);
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> options = new ArrayList<>(List.of("on", "off", "clear"));
        for (Player p : getServer().getOnlinePlayers()) options.add(p.getName());
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    private static void say(CommandSender to, String text, NamedTextColor color) {
        to.sendMessage(Component.text("[BlinkDodge] " + text, color));
    }
}
