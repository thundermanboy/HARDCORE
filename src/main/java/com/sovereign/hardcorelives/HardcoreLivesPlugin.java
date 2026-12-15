package com.sovereign.hardcorelives;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay.TextAlignment;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.bukkit.block.data.BlockData;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

public final class HardcoreLivesPlugin extends org.bukkit.plugin.java.JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private static final long HOUR = 3_600_000L;
    private static final long SECOND = 1_000L;
    private YamlConfiguration playersData;
    private File playersFile;
    private final Map<UUID, BossBar> bars = new HashMap<>();
    private final Map<UUID, UUID> lethalPlayerHits = new HashMap<>();
    private final Map<UUID, TextDisplay> lifeDisplays = new HashMap<>();
    private World hubWorld;
    private boolean pasteInProgress;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        playersFile = new File(getDataFolder(), "players.yml");
        loadPlayers();
        getServer().getPluginManager().registerEvents(this, this);
        if (getCommand("hardcore") != null) {
            getCommand("hardcore").setExecutor(this);
            getCommand("hardcore").setTabCompleter(this);
        }
        if (getCommand("hub") != null) {
            getCommand("hub").setExecutor(this);
        }
        createOrLoadHub();
        applyHardcoreHeartsToSurvivalWorld();
        Bukkit.getScheduler().runTaskTimer(this, this::tickLivesAndBars, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(this, this::maintainHubEnvironment, 1L, 1L);
        getLogger().info("HardcoreLives enabled. Maximum lives: " + getMaxLives());
    }

    @Override
    public void onDisable() {
        savePlayers();
        for (BossBar bar : bars.values()) bar.removeAll();
        bars.clear();
        for (TextDisplay display : lifeDisplays.values()) if (display != null && display.isValid()) display.remove();
        lifeDisplays.clear();
    }

    private void loadPlayers() {
        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        if (!playersFile.exists()) {
            try { playersFile.createNewFile(); } catch (IOException e) { getLogger().severe("Could not create players.yml: " + e.getMessage()); }
        }
        playersData = YamlConfiguration.loadConfiguration(playersFile);
    }

    private synchronized void savePlayers() {
        try { playersData.save(playersFile); } catch (IOException e) { getLogger().severe("Could not save player lives: " + e.getMessage()); }
    }

    private int getMaxLives() { return Math.max(1, getConfig().getInt("max-lives", 8)); }
    private long regenMillis() { return Math.max(1, getConfig().getInt("life-regeneration-hours", 24)) * HOUR; }
    private String path(UUID id, String key) { return id + "." + key; }

    private void ensureProfile(UUID id) {
        String livesPath = path(id, "lives");
        if (!playersData.contains(livesPath)) {
            playersData.set(livesPath, getMaxLives());
            playersData.set(path(id, "next-life-at"), 0L);
            playersData.set(path(id, "in-hub"), false);
            savePlayers();
        }
    }

    private int lives(UUID id) {
        ensureProfile(id);
        return Math.max(0, Math.min(getMaxLives(), playersData.getInt(path(id, "lives"), getMaxLives())));
    }

    private void setLives(UUID id, int amount) {
        ensureProfile(id);
        int value = Math.max(0, Math.min(getMaxLives(), amount));
        playersData.set(path(id, "lives"), value);
        if (value >= getMaxLives()) playersData.set(path(id, "next-life-at"), 0L);
        else if (playersData.getLong(path(id, "next-life-at"), 0L) <= 0L) playersData.set(path(id, "next-life-at"), System.currentTimeMillis() + regenMillis());
        if (value <= 0) playersData.set(path(id, "in-hub"), true);
        savePlayers();
    }

    private long nextLifeAt(UUID id) {
        ensureProfile(id);
        return playersData.getLong(path(id, "next-life-at"), 0L);
    }

    private boolean isMarkedInHub(UUID id) {
        ensureProfile(id);
        return playersData.getBoolean(path(id, "in-hub"), false);
    }

    private void setMarkedInHub(UUID id, boolean value) {
        ensureProfile(id);
        playersData.set(path(id, "in-hub"), value);
        savePlayers();
    }

    private void applyHardcoreHeartsToSurvivalWorld() {
        if (!getConfig().getBoolean("enable-hardcore-hearts", true)) return;
        String survivalWorldName = getConfig().getString("survival-world", "world");
        World survivalWorld = Bukkit.getWorld(survivalWorldName);
        if (survivalWorld != null && !survivalWorld.equals(hubWorld)) {
            survivalWorld.setHardcore(true);
            getLogger().info("Enabled Minecraft Hardcore hearts in survival world: " + survivalWorldName);
        } else if (survivalWorld == null) {
            getLogger().warning("Survival world '" + survivalWorldName + "' is not loaded yet; Hardcore hearts will be enabled when it loads.");
        }
    }

    private void updateLifeDisplay(Player player) {
        UUID id = player.getUniqueId();
        TextDisplay display = lifeDisplays.get(id);
        if (display != null && (!display.isValid() || !display.getWorld().equals(player.getWorld()))) {
            if (display.isValid()) display.remove();
            lifeDisplays.remove(id);
            display = null;
        }

        Location displayLocation = player.getLocation().clone().add(0.0, 2.65, 0.0);
        if (display == null) {
            display = player.getWorld().spawn(displayLocation, TextDisplay.class, text -> {
                text.setBillboard(Display.Billboard.CENTER);
                text.setAlignment(TextAlignment.CENTER);
                text.setSeeThrough(true);
                text.setShadowed(true);
                text.setDefaultBackground(false);
                text.setPersistent(false);
                text.setInvulnerable(true);
                text.setGravity(false);
                text.setSilent(true);
            });
            lifeDisplays.put(id, display);
        }

        int count = lives(id);
        display.setText(ChatColor.RED + "❤ " + ChatColor.WHITE + count + "/" + getMaxLives() + " lives");
        if (display.getLocation().distanceSquared(displayLocation) > 0.01) {
            display.teleport(displayLocation);
        }
    }

    private void removeLifeDisplay(UUID id) {
        TextDisplay display = lifeDisplays.remove(id);
        if (display != null && display.isValid()) display.remove();
    }

    private void createOrLoadHub() {
        String worldName = getConfig().getString("hub-world", "HardcoreHub");
        hubWorld = Bukkit.getWorld(worldName);
        if (hubWorld == null) {
            File worldFolder = new File(Bukkit.getWorldContainer(), worldName);
            if (!worldFolder.exists()) {
                getConfig().set("hub-pasted", false);
                saveConfig();
            }
            WorldCreator creator = new WorldCreator(worldName);
            creator.generator(new VoidChunkGenerator());
            creator.generateStructures(false);
            hubWorld = Bukkit.createWorld(creator);
        }
        if (hubWorld == null) {
            getLogger().severe("Could not create/load hub world " + worldName);
            return;
        }
        hubWorld.setTime(6000L);
        hubWorld.setStorm(false);
        hubWorld.setThundering(false);
        Location spawn = getHubSpawn();
        hubWorld.setSpawnLocation(spawn);
        if (!getConfig().getBoolean("hub-pasted", false)) startSchematicPaste();
    }

    /** Keeps the waiting hub visually fixed without relying on GameRule API members
     * that are not present in the targeted Spigot 26.2 API. Mob spawning and
     * weather changes are also blocked by the hub event handlers below.
     */
    private void maintainHubEnvironment() {
        if (hubWorld == null) return;
        if (hubWorld.getTime() != 6000L) hubWorld.setTime(6000L);
        if (hubWorld.hasStorm()) hubWorld.setStorm(false);
        if (hubWorld.isThundering()) hubWorld.setThundering(false);
    }

    private Location getHubSpawn() {
        if (hubWorld == null) return null;
        return new Location(hubWorld,
                getConfig().getDouble("hub-spawn.x", 139.5),
                getConfig().getDouble("hub-spawn.y", 75.0),
                getConfig().getDouble("hub-spawn.z", 148.5),
                (float) getConfig().getDouble("hub-spawn.yaw", 0.0),
                (float) getConfig().getDouble("hub-spawn.pitch", 0.0));
    }

    private Location getSurvivalSpawn() {
        String worldName = getConfig().getString("survival-spawn.world", getConfig().getString("survival-world", "world"));
        World world = Bukkit.getWorld(worldName);
        if (world == null) world = Bukkit.getWorlds().stream().filter(w -> !w.equals(hubWorld)).findFirst().orElse(null);
        if (world == null) return Bukkit.getWorlds().getFirst().getSpawnLocation();
        if (getConfig().contains("survival-spawn.x")) {
            return new Location(world, getConfig().getDouble("survival-spawn.x"), getConfig().getDouble("survival-spawn.y"), getConfig().getDouble("survival-spawn.z"),
                    (float) getConfig().getDouble("survival-spawn.yaw", 0), (float) getConfig().getDouble("survival-spawn.pitch", 0));
        }
        return world.getSpawnLocation();
    }

    private void startSchematicPaste() {
        if (pasteInProgress || hubWorld == null) return;
        pasteInProgress = true;
        try {
            if (!new File(getDataFolder(), "sakura.hcl.gz").exists()) saveResource("sakura.hcl.gz", false);
            File schematic = new File(getDataFolder(), "sakura.hcl.gz");
            HubSchematic data = readSchematic(schematic);
            BlockData[] palette = new BlockData[data.palette.length];
            for (int i = 0; i < data.palette.length; i++) {
                try { palette[i] = Bukkit.createBlockData(data.palette[i]); }
                catch (IllegalArgumentException ex) {
                    getLogger().warning("Unsupported block state in SakuraSpawn: " + data.palette[i] + ". It will be skipped.");
                    palette[i] = Material.AIR.createBlockData();
                }
            }
            int originX = getConfig().getInt("hub-paste-x", 0);
            int originY = getConfig().getInt("hub-paste-y", 0);
            int originZ = getConfig().getInt("hub-paste-z", 0);
            int chunksX = (data.sizeX + 15) / 16;
            int chunksZ = (data.sizeZ + 15) / 16;
            for (int cx = 0; cx < chunksX; cx++) for (int cz = 0; cz < chunksZ; cz++) hubWorld.getChunkAt((originX >> 4) + cx, (originZ >> 4) + cz).load(true);
            getLogger().info("Pasting SakuraSpawn: " + data.positions.length + " blocks across " + chunksX * chunksZ + " chunks.");
            final int[] cursor = {0};
            int perTick = Math.max(250, getConfig().getInt("paste-blocks-per-tick", 4000));
            Bukkit.getScheduler().runTaskTimer(this, task -> {
                int end = Math.min(data.positions.length, cursor[0] + perTick);
                for (; cursor[0] < end; cursor[0]++) {
                    int packed = data.positions[cursor[0]];
                    int paletteIndex = data.paletteIndexes[cursor[0]];
                    int x = packed % data.sizeX;
                    int z = (packed / data.sizeX) % data.sizeZ;
                    int y = packed / (data.sizeX * data.sizeZ);
                    Block block = hubWorld.getBlockAt(originX + x, originY + y, originZ + z);
                    BlockData blockData = palette[paletteIndex];
                    if (blockData.getMaterial() != Material.AIR) block.setBlockData(blockData, false);
                }
                if (cursor[0] >= data.positions.length) {
                    task.cancel();
                    pasteInProgress = false;
                    getConfig().set("hub-pasted", true);
                    saveConfig();
                    Location spawn = getHubSpawn();
                    hubWorld.setSpawnLocation(spawn);
                    for (Player online : Bukkit.getOnlinePlayers()) {
                        if (isMarkedInHub(online.getUniqueId())) online.teleport(spawn, PlayerTeleportEvent.TeleportCause.PLUGIN);
                    }
                    getLogger().info("SakuraSpawn paste complete. Hub spawn: " + spawn.getBlockX() + ", " + spawn.getBlockY() + ", " + spawn.getBlockZ());
                }
            }, 1L, 1L);
        } catch (Exception e) {
            pasteInProgress = false;
            getLogger().severe("Could not paste SakuraSpawn: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private HubSchematic readSchematic(File file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(new FileInputStream(file))))) {
            byte[] magic = in.readNBytes(8);
            if (!java.util.Arrays.equals(magic, new byte[]{'H','C','L','H','U','B','1',0})) throw new IOException("Invalid SakuraSpawn data file.");
            int sx = in.readInt(), sy = in.readInt(), sz = in.readInt();
            int paletteCount = in.readInt();
            String[] palette = new String[paletteCount];
            for (int i = 0; i < paletteCount; i++) {
                int len = in.readUnsignedShort();
                palette[i] = new String(in.readNBytes(len), java.nio.charset.StandardCharsets.UTF_8);
            }
            int count = in.readInt();
            int[] positions = new int[count];
            int[] indexes = new int[count];
            for (int i = 0; i < count; i++) { positions[i] = in.readInt(); indexes[i] = in.readUnsignedShort(); }
            return new HubSchematic(sx, sy, sz, palette, positions, indexes);
        }
    }

    private record HubSchematic(int sizeX, int sizeY, int sizeZ, String[] palette, int[] positions, int[] paletteIndexes) {
        int blockCount() { return positions.length; }
    }

    private void tickLivesAndBars() {
        long now = System.currentTimeMillis();
        boolean anyChanged = false;
        for (String key : new ArrayList<>(playersData.getKeys(false))) {
            UUID id;
            try { id = UUID.fromString(key); } catch (IllegalArgumentException ignored) { continue; }
            int count = lives(id);
            long due = nextLifeAt(id);
            boolean changed = false;
            while (count < getMaxLives() && due > 0 && now >= due) {
                count++;
                due += regenMillis();
                changed = true;
                anyChanged = true;
            }
            if (count >= getMaxLives()) due = 0L;
            if (changed) {
                playersData.set(path(id, "lives"), count);
                playersData.set(path(id, "next-life-at"), due);
                getLogger().info("Player " + id + " regenerated a life. Lives: " + count + "/" + getMaxLives());
            }
            Player player = Bukkit.getPlayer(id);
            if (player != null && isMarkedInHub(id)) updateHubBar(player);
        }
        if (anyChanged) savePlayers();
        for (Player online : Bukkit.getOnlinePlayers()) updateLifeDisplay(online);
    }

    private void updateHubBar(Player player) {
        BossBar bar = bars.computeIfAbsent(player.getUniqueId(), id -> Bukkit.createBossBar("", BarColor.PURPLE, BarStyle.SOLID));
        if (!bar.getPlayers().contains(player)) bar.addPlayer(player);
        int count = lives(player.getUniqueId());
        if (count <= 0) {
            long remaining = Math.max(0L, nextLifeAt(player.getUniqueId()) - System.currentTimeMillis());
            bar.setTitle(ChatColor.LIGHT_PURPLE + "Next life in " + formatTime(remaining));
            bar.setProgress(Math.max(0.0, Math.min(1.0, remaining / (double) regenMillis())));
        } else {
            bar.setTitle(ChatColor.GREEN + "You have " + count + "/" + getMaxLives() + " lives. Use /hardcore start to return.");
            bar.setProgress(1.0);
        }
    }

    private String formatTime(long millis) {
        long seconds = Math.max(0, millis / SECOND);
        long hours = seconds / 3600; long minutes = (seconds % 3600) / 60; long secs = seconds % 60;
        return String.format("%02d:%02d:%02d", hours, minutes, secs);
    }

    private void sendToHub(Player player, boolean forceAdventure) {
        if (hubWorld == null) { player.sendMessage(ChatColor.RED + "The Hardcore hub is not ready yet. Please contact an admin."); return; }
        setMarkedInHub(player.getUniqueId(), true);
        if (forceAdventure) player.setGameMode(GameMode.ADVENTURE);
        player.teleport(getHubSpawn(), PlayerTeleportEvent.TeleportCause.PLUGIN);
        updateHubBar(player);
        player.sendTitle(ChatColor.DARK_PURPLE + "SakuraSpawn", ChatColor.LIGHT_PURPLE + "You are waiting for your next life", 10, 60, 20);
    }

    private void sendToSurvival(Player player) {
        setMarkedInHub(player.getUniqueId(), false);
        BossBar bar = bars.remove(player.getUniqueId());
        if (bar != null) bar.removePlayer(player);
        player.setGameMode(GameMode.SURVIVAL);
        player.teleport(getSurvivalSpawn(), PlayerTeleportEvent.TeleportCause.PLUGIN);
        player.sendTitle(ChatColor.GREEN + "Welcome back", ChatColor.WHITE + "You have " + lives(player.getUniqueId()) + " lives remaining", 10, 50, 20);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        ensureProfile(player.getUniqueId());
        tickSinglePlayer(player);
        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline()) return;
            if (lives(player.getUniqueId()) <= 0 || isMarkedInHub(player.getUniqueId())) sendToHub(player, lives(player.getUniqueId()) <= 0);
            else if (hubWorld != null && player.getWorld().equals(hubWorld)) sendToSurvival(player);
            updateLifeDisplay(player);
        });
    }

    private void tickSinglePlayer(Player player) {
        UUID id = player.getUniqueId();
        int count = lives(id); long due = nextLifeAt(id); long now = System.currentTimeMillis();
        while (count < getMaxLives() && due > 0 && now >= due) { count++; due += regenMillis(); }
        if (count >= getMaxLives()) due = 0;
        playersData.set(path(id, "lives"), count); playersData.set(path(id, "next-life-at"), due); savePlayers();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (lives(player.getUniqueId()) <= 0) {
            event.setRespawnLocation(getHubSpawn());
            setMarkedInHub(player.getUniqueId(), true);
            Bukkit.getScheduler().runTask(this, () -> { if (player.isOnline()) sendToHub(player, true); });
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        if (hubWorld != null && player.getWorld().equals(hubWorld) && lives(player.getUniqueId()) > 0 && !player.hasPermission("hardcore.admin") && !isMarkedInHub(player.getUniqueId())) {
            Bukkit.getScheduler().runTask(this, () -> player.teleport(getSurvivalSpawn(), PlayerTeleportEvent.TeleportCause.PLUGIN));
        }
        if (hubWorld != null && player.getWorld().equals(hubWorld) && (lives(player.getUniqueId()) <= 0 || isMarkedInHub(player.getUniqueId()))) {
            Bukkit.getScheduler().runTask(this, () -> { if (player.isOnline()) { if (lives(player.getUniqueId()) <= 0) player.setGameMode(GameMode.ADVENTURE); updateHubBar(player); } });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        if (event.getTo() == null || hubWorld == null || !event.getTo().getWorld().equals(hubWorld)) return;
        Player p = event.getPlayer();
        if (lives(p.getUniqueId()) > 0 && !p.hasPermission("hardcore.admin") && !isMarkedInHub(p.getUniqueId())) {
            event.setTo(getSurvivalSpawn());
        } else if (lives(p.getUniqueId()) <= 0 && p.getGameMode() != GameMode.ADVENTURE) {
            p.setGameMode(GameMode.ADVENTURE);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (hubWorld == null) return;
        Player p = event.getPlayer();
        if (event.getTo() != null && event.getTo().getWorld().equals(hubWorld)) {
            if (lives(p.getUniqueId()) > 0 && !p.hasPermission("hardcore.admin") && !isMarkedInHub(p.getUniqueId())) event.setCancelled(true);
        } else if (lives(p.getUniqueId()) <= 0 && event.getTo() != null && !event.getTo().getWorld().equals(hubWorld)) {
            event.setTo(getHubSpawn());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(org.bukkit.event.entity.PlayerDeathEvent event) {
        Player victim = event.getEntity();
        UUID victimId = victim.getUniqueId();
        int before = lives(victimId);
        if (before <= 0) return;
        UUID killerId = lethalPlayerHits.remove(victimId);
        Player killer = killerId == null ? null : Bukkit.getPlayer(killerId);
        setLives(victimId, before - 1);
        if (killer != null && !killer.getUniqueId().equals(victimId) && lives(killer.getUniqueId()) < getMaxLives()) {
            int killerBefore = lives(killer.getUniqueId());
            setLives(killer.getUniqueId(), killerBefore + 1);
            killer.sendMessage(ChatColor.GREEN + "You stole a life from " + victim.getName() + "! " + ChatColor.WHITE + lives(killer.getUniqueId()) + "/" + getMaxLives() + " lives.");
            victim.sendMessage(ChatColor.RED + killer.getName() + " stole one of your lives.");
        } else if (killer != null && !killer.getUniqueId().equals(victimId)) {
            killer.sendMessage(ChatColor.GRAY + victim.getName() + " lost a life, but you are already at the maximum.");
        }
        if (before - 1 <= 0) {
            setMarkedInHub(victimId, true);
            victim.sendMessage(ChatColor.DARK_PURPLE + "You have lost all your lives. You are now waiting in SakuraSpawn.");
        } else {
            victim.sendMessage(ChatColor.RED + "You lost a life. Remaining: " + (before - 1) + "/" + getMaxLives());
        }
    }

    // Hub protection: Creative players may edit; every other mode is protected.
    private boolean protectedHub(World world) { return hubWorld != null && world != null && world.equals(hubWorld); }
    private boolean canEditHub(Player player) { return player.getGameMode() == GameMode.CREATIVE; }

    @EventHandler(ignoreCancelled = true) public void onBreak(BlockBreakEvent e) { if (protectedHub(e.getBlock().getWorld()) && !canEditHub(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onPlace(BlockPlaceEvent e) { if (protectedHub(e.getBlock().getWorld()) && !canEditHub(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onInteract(PlayerInteractEvent e) { if (protectedHub(e.getPlayer().getWorld()) && !canEditHub(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onInteractEntity(PlayerInteractEntityEvent e) { if (protectedHub(e.getPlayer().getWorld()) && !canEditHub(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onInventoryOpen(InventoryOpenEvent e) { if (e.getPlayer() instanceof Player p && protectedHub(p.getWorld()) && !canEditHub(p)) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onDrop(PlayerDropItemEvent e) { if (protectedHub(e.getPlayer().getWorld()) && !canEditHub(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onPickup(EntityPickupItemEvent e) { if (e.getEntity() instanceof Player p && protectedHub(p.getWorld()) && !canEditHub(p)) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onFood(FoodLevelChangeEvent e) { if (e.getEntity() instanceof Player p && protectedHub(p.getWorld())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (protectedHub(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void trackLethalPlayerHit(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        UUID victimId = victim.getUniqueId();
        if (e instanceof EntityDamageByEntityEvent byEntity) {
            Player attacker = null;
            if (byEntity.getDamager() instanceof Player direct) attacker = direct;
            else if (byEntity.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) attacker = shooter;
            if (attacker != null && e.getFinalDamage() >= victim.getHealth()) lethalPlayerHits.put(victimId, attacker.getUniqueId());
            else lethalPlayerHits.remove(victimId);
        } else {
            lethalPlayerHits.remove(victimId);
        }
    }
    @EventHandler(ignoreCancelled = true) public void onEntityExplode(EntityExplodeEvent e) { if (protectedHub(e.getLocation().getWorld())) e.blockList().clear(); }
    @EventHandler(ignoreCancelled = true) public void onBlockExplode(BlockExplodeEvent e) { if (protectedHub(e.getBlock().getWorld())) e.blockList().clear(); }
    @EventHandler(ignoreCancelled = true) public void onBurn(BlockBurnEvent e) { if (protectedHub(e.getBlock().getWorld())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onIgnite(BlockIgniteEvent e) { if (protectedHub(e.getBlock().getWorld())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onFluid(BlockFromToEvent e) { if (protectedHub(e.getBlock().getWorld())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onSpread(BlockSpreadEvent e) { if (protectedHub(e.getBlock().getWorld())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onGrow(BlockGrowEvent e) { if (protectedHub(e.getBlock().getWorld())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onFade(BlockFadeEvent e) { if (protectedHub(e.getBlock().getWorld())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onLeavesDecay(LeavesDecayEvent e) { if (protectedHub(e.getBlock().getWorld())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onCreatureSpawn(CreatureSpawnEvent e) { if (protectedHub(e.getLocation().getWorld())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onHangingBreak(HangingBreakEvent e) {
        if (!protectedHub(e.getEntity().getWorld())) return;
        if (e instanceof HangingBreakByEntityEvent byEntity && byEntity.getRemover() instanceof Player p && canEditHub(p)) return;
        e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onHangingPlace(HangingPlaceEvent e) { if (protectedHub(e.getBlock().getWorld()) && !canEditHub(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onWeather(WeatherChangeEvent e) { if (protectedHub(e.getWorld()) && e.toWeatherState()) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onThunder(ThunderChangeEvent e) { if (protectedHub(e.getWorld()) && e.toThunderState()) e.setCancelled(true); }

    @EventHandler
    public void onSurvivalWorldLoad(WorldLoadEvent event) {
        if (getConfig().getBoolean("enable-hardcore-hearts", true)
                && event.getWorld().getName().equals(getConfig().getString("survival-world", "world"))
                && !event.getWorld().equals(hubWorld)) {
            event.getWorld().setHardcore(true);
            getLogger().info("Enabled Minecraft Hardcore hearts in survival world: " + event.getWorld().getName());
        }
    }

    @EventHandler public void onQuit(PlayerQuitEvent event) { UUID id = event.getPlayer().getUniqueId(); lethalPlayerHits.remove(id); removeLifeDisplay(id); BossBar bar = bars.remove(id); if (bar != null) bar.removePlayer(event.getPlayer()); }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        // Standalone /hub: eliminated players may visit their waiting hub; admins may visit at any time.
        if (command.getName().equalsIgnoreCase("hub")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(ChatColor.RED + "Only players can use /hub.");
                return true;
            }
            boolean admin = player.hasPermission("hardcore.admin");
            boolean eliminatedOrWaiting = lives(player.getUniqueId()) <= 0 || isMarkedInHub(player.getUniqueId());
            if (!admin && !eliminatedOrWaiting) {
                player.sendMessage(ChatColor.RED + "Only eliminated players can use /hub.");
                return true;
            }
            sendToHub(player, true);
            if (admin && !eliminatedOrWaiting) {
                player.sendMessage(ChatColor.YELLOW + "Admin hub visit: use /hardcore start to return to survival.");
            }
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) { sendHelp(sender); return true; }
        String sub = args[0].toLowerCase();
        if (sub.equals("start")) {
            if (!(sender instanceof Player p)) { sender.sendMessage("Players only."); return true; }
            if (lives(p.getUniqueId()) <= 0) {
                long remaining = Math.max(0, nextLifeAt(p.getUniqueId()) - System.currentTimeMillis());
                p.sendMessage(ChatColor.RED + "You do not have a life yet. Time remaining: " + formatTime(remaining));
                return true;
            }
            if (isMarkedInHub(p.getUniqueId()) || (hubWorld != null && p.getWorld().equals(hubWorld))) sendToSurvival(p);
            else p.sendMessage(ChatColor.GREEN + "You are already in survival.");
            return true;
        }
        if (sub.equals("lives") && args.length == 2) {
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) { sender.sendMessage(ChatColor.RED + "That player is not online."); return true; }
            sender.sendMessage(ChatColor.LIGHT_PURPLE + target.getName() + " has " + lives(target.getUniqueId()) + "/" + getMaxLives() + " lives.");
            return true;
        }
        if (sub.equals("hub")) {
            if (!(sender instanceof Player p) || !sender.hasPermission("hardcore.admin")) { sender.sendMessage(ChatColor.RED + "You need hardcore.admin and must be a player."); return true; }
            if (hubWorld != null) { p.teleport(getHubSpawn()); p.sendMessage(ChatColor.GREEN + "Teleported to SakuraSpawn. Switch to Creative to edit it."); }
            return true;
        }
        if (sub.equals("sethub")) {
            if (!(sender instanceof Player p) || !sender.hasPermission("hardcore.admin")) { sender.sendMessage(ChatColor.RED + "You need hardcore.admin and must be a player."); return true; }
            if (hubWorld == null || !p.getWorld().equals(hubWorld)) { p.sendMessage(ChatColor.RED + "Use /hardcore hub first, then stand at your desired hub waiting spawn."); return true; }
            Location l = p.getLocation();
            getConfig().set("hub-spawn.x", l.getX()); getConfig().set("hub-spawn.y", l.getY()); getConfig().set("hub-spawn.z", l.getZ());
            getConfig().set("hub-spawn.yaw", l.getYaw()); getConfig().set("hub-spawn.pitch", l.getPitch()); saveConfig();
            hubWorld.setSpawnLocation(l); p.sendMessage(ChatColor.GREEN + "SakuraSpawn waiting location saved."); return true;
        }
        if (sub.equals("setspawn")) {
            if (!(sender instanceof Player p) || !sender.hasPermission("hardcore.admin")) { sender.sendMessage(ChatColor.RED + "You need hardcore.admin and must be a player."); return true; }
            if (hubWorld != null && p.getWorld().equals(hubWorld)) { p.sendMessage(ChatColor.RED + "You cannot set the survival spawn inside the hub world."); return true; }
            Location l = p.getLocation(); getConfig().set("survival-spawn.world", l.getWorld().getName());
            getConfig().set("survival-spawn.x", l.getX()); getConfig().set("survival-spawn.y", l.getY()); getConfig().set("survival-spawn.z", l.getZ());
            getConfig().set("survival-spawn.yaw", l.getYaw()); getConfig().set("survival-spawn.pitch", l.getPitch()); saveConfig();
            p.sendMessage(ChatColor.GREEN + "Survival return spawn saved."); return true;
        }
        if (sub.equals("give") || sub.equals("set")) {
            if (!sender.hasPermission("hardcore.admin")) { sender.sendMessage(ChatColor.RED + "You need hardcore.admin."); return true; }
            if (args.length != 3) { sender.sendMessage(ChatColor.RED + "Usage: /hardcore " + sub + " <player> <amount>"); return true; }

            OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
            Player onlineTarget = target.getPlayer();
            if (onlineTarget == null && !target.hasPlayedBefore()) {
                sender.sendMessage(ChatColor.RED + "That player has never joined this server.");
                return true;
            }

            int amount;
            try { amount = Integer.parseInt(args[2]); }
            catch (NumberFormatException ex) { sender.sendMessage(ChatColor.RED + "Amount must be a whole number."); return true; }

            if (sub.equals("give") && amount <= 0) {
                sender.sendMessage(ChatColor.RED + "The amount to give must be at least 1.");
                return true;
            }
            if (sub.equals("set") && (amount < 0 || amount > getMaxLives())) {
                sender.sendMessage(ChatColor.RED + "Lives must be between 0 and " + getMaxLives() + ".");
                return true;
            }

            int before = lives(target.getUniqueId());
            int after = sub.equals("give") ? (int) Math.min((long) getMaxLives(), (long) before + amount) : amount;
            setLives(target.getUniqueId(), after);

            String targetName = target.getName() == null ? args[1] : target.getName();
            sender.sendMessage(ChatColor.GREEN + targetName + " now has " + after + "/" + getMaxLives()
                    + " lives. " + (sub.equals("give") ? "Added " + (after - before) + " life/lives." : ""));

            if (onlineTarget != null) {
                onlineTarget.sendMessage(ChatColor.GREEN + "An admin " + (sub.equals("give") ? "gave you " + (after - before) : "set your lives to " + after)
                        + (sub.equals("give") ? " life/lives." : ".") + " You now have " + after + "/" + getMaxLives() + " lives.");
                if (after > 0 && isMarkedInHub(target.getUniqueId())) {
                    updateHubBar(onlineTarget);
                    onlineTarget.sendMessage(ChatColor.YELLOW + "You can return to survival using /hardcore start.");
                }
                if (after <= 0) sendToHub(onlineTarget, true);
            }
            return true;
        }
        if (sub.equals("reload")) {
            if (!sender.hasPermission("hardcore.admin")) { sender.sendMessage(ChatColor.RED + "You need hardcore.admin."); return true; }
            reloadConfig(); sender.sendMessage(ChatColor.GREEN + "HardcoreLives config reloaded. The life data was not changed."); return true;
        }
        sender.sendMessage(ChatColor.RED + "Unknown subcommand. Use /hardcore help.");
        return true;
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(ChatColor.LIGHT_PURPLE + "--- HardcoreLives ---");
        sender.sendMessage(ChatColor.WHITE + "/hardcore - Show your lives");
        sender.sendMessage(ChatColor.WHITE + "/hardcore start - Return to survival when you have a life");
        sender.sendMessage(ChatColor.WHITE + "/hub - Go to SakuraSpawn (eliminated players and admins)");
        sender.sendMessage(ChatColor.WHITE + "/hardcore lives <player> - Check an online player's lives");
        if (sender.hasPermission("hardcore.admin")) {
            sender.sendMessage(ChatColor.YELLOW + "/hardcore give <player> <amount> - Give lives");
            sender.sendMessage(ChatColor.YELLOW + "/hardcore set <player> <amount> - Set lives");
            sender.sendMessage(ChatColor.YELLOW + "/hardcore hub - Teleport to SakuraSpawn");
            sender.sendMessage(ChatColor.YELLOW + "/hardcore sethub - Set hub waiting spawn");
            sender.sendMessage(ChatColor.YELLOW + "/hardcore setspawn - Set survival return spawn");
            sender.sendMessage(ChatColor.YELLOW + "/hardcore reload - Reload config");
            sender.sendMessage(ChatColor.GRAY + "Hub building is allowed only while in Creative mode.");
        }
        if (sender instanceof Player p) sender.sendMessage(ChatColor.LIGHT_PURPLE + "Your lives: " + lives(p.getUniqueId()) + "/" + getMaxLives());
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> opts = new ArrayList<>(List.of("start", "lives", "help"));
            if (sender.hasPermission("hardcore.admin")) opts.addAll(List.of("give", "set", "hub", "sethub", "setspawn", "reload"));
            return opts.stream().filter(s -> s.startsWith(args[0].toLowerCase())).toList();
        }
        if (args.length == 2 && sender.hasPermission("hardcore.admin") && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("set") || args[0].equalsIgnoreCase("lives"))) return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(n -> n.toLowerCase().startsWith(args[1].toLowerCase())).toList();
        return List.of();
    }
}
