package com.miplugin.protecciones.lives;

import com.miplugin.protecciones.ProteccionesPlugin;
import org.bukkit.Location;
import org.bukkit.Statistic;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class LivesManager {

    private final ProteccionesPlugin plugin;
    private final File file;
    private boolean persistenceBlocked;
    private final Map<UUID, Integer> deaths = new HashMap<>();
    private final Map<UUID, Integer> bonusLives = new HashMap<>(); // vidas extra: tiempo jugado, compras, admin
    private final Map<UUID, Integer> playtimeMilestonesAwarded = new HashMap<>();
    private final Map<UUID, int[]> firstClaimCoords = new HashMap<>(); // [x, z]
    private final Map<UUID, String> firstClaimWorld = new HashMap<>();

    public LivesManager(ProteccionesPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "vidas.yml");
    }

    public int getStartingLives() {
        return plugin.getConfig().getInt("starting-lives", 15);
    }

    public int getDeaths(UUID player) {
        return deaths.getOrDefault(player, 0);
    }

    public int getBonusLives(UUID player) {
        return bonusLives.getOrDefault(player, 0);
    }

    public int getRemainingLives(UUID player) {
        return Math.max(0, getStartingLives() + getBonusLives(player) - getDeaths(player));
    }

    public boolean isRaided(UUID player) {
        return getRemainingLives(player) <= 0;
    }

    /** Suma (o resta, si amount es negativo) vidas extra permanentes a un jugador. */
    public void addBonusLives(UUID player, int amount) {
        bonusLives.merge(player, amount, Integer::sum);
        save();
    }

    /** Registra una muerte y devuelve true si esta muerte fue la que dejó al jugador en 0 vidas (recién raideado). */
    public boolean registerDeath(UUID player) {
        int before = getRemainingLives(player);
        deaths.merge(player, 1, Integer::sum);
        save();
        int after = getRemainingLives(player);
        return before > 0 && after <= 0;
    }

    /**
     * Revisa si el jugador ya acumuló suficiente tiempo jugado para ganar vidas extra
     * automáticamente (config: lives-per-days-played). Se debe llamar periódicamente
     * para jugadores conectados (el tiempo jugado solo se acumula estando en línea).
     * Devuelve la cantidad de vidas nuevas otorgadas en esta revisión (0 si ninguna).
     */
    public int checkPlaytimeMilestone(Player player) {
        if (!plugin.getConfig().getBoolean("lives-per-days-played.enabled", true)) return 0;

        int intervalDays = Math.max(1, plugin.getConfig().getInt("lives-per-days-played.days", 500));
        long ticksPlayed = player.getStatistic(Statistic.PLAY_ONE_MINUTE);
        int daysPlayed = (int) (ticksPlayed / 24000L);
        int milestonesEarned = daysPlayed / intervalDays;

        UUID id = player.getUniqueId();
        int alreadyAwarded = playtimeMilestonesAwarded.getOrDefault(id, 0);
        if (milestonesEarned <= alreadyAwarded) return 0;

        int newLives = milestonesEarned - alreadyAwarded;
        playtimeMilestonesAwarded.put(id, milestonesEarned);
        addBonusLives(id, newLives);
        return newLives;
    }

    /** Registra la ubicación de la PRIMERA protección que el jugador haya creado en su vida (no se sobreescribe). */
    public void registerFirstClaimIfAbsent(UUID player, Location loc) {
        if (firstClaimCoords.containsKey(player)) return;
        firstClaimCoords.put(player, new int[]{loc.getBlockX(), loc.getBlockZ()});
        firstClaimWorld.put(player, loc.getWorld() != null ? loc.getWorld().getName() : "world");
        save();
    }

    public int[] getFirstClaimCoords(UUID player) {
        return firstClaimCoords.get(player);
    }

    public void load() {
        deaths.clear();
        bonusLives.clear();
        playtimeMilestonesAwarded.clear();
        firstClaimCoords.clear();
        firstClaimWorld.clear();
        persistenceBlocked = false;
        if (!file.exists()) return;

        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            persistenceBlocked = true;
            plugin.getLogger().severe("vidas.yml está dañado o no se puede leer. Se conservará sin sobrescribir para evitar pérdida de datos: " + e.getMessage());
            return;
        }
        var section = yaml.getConfigurationSection("jugadores");
        if (section == null) {
            persistenceBlocked = true;
            plugin.getLogger().severe("vidas.yml no contiene la sección 'jugadores'. Se conservará el archivo original y se bloqueará el guardado automático.");
            return;
        }

        for (String key : section.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                String base = key + ".";
                for (String field : new String[]{"muertes", "vidasExtra", "hitosTiempoJugado"}) {
                    if (section.isSet(base + field)
                            && (!section.isInt(base + field) || section.getInt(base + field) < 0)) {
                        throw new IllegalArgumentException("Valor inválido en " + base + field);
                    }
                }

                int deathCount = section.getInt(base + "muertes", 0);
                deaths.put(id, deathCount);

                int bonus = section.getInt(base + "vidasExtra", 0);
                bonusLives.put(id, bonus);

                int milestones = section.getInt(base + "hitosTiempoJugado", 0);
                playtimeMilestonesAwarded.put(id, milestones);

                if (section.isSet(key + ".primeraProteccion.x")) {
                    String claimPath = key + ".primeraProteccion.";
                    if (!section.isInt(claimPath + "x") || !section.isInt(claimPath + "z")) {
                        throw new IllegalArgumentException("Coordenadas inválidas en " + claimPath);
                    }
                    int x = section.getInt(claimPath + "x");
                    int z = section.getInt(claimPath + "z");
                    String world = section.getString(claimPath + "world", "world");
                    if (world == null || world.isBlank()
                            || Math.abs((long) x) > 29_999_984L
                            || Math.abs((long) z) > 29_999_984L) {
                        throw new IllegalArgumentException("Mundo o coordenadas inválidas en " + claimPath);
                    }
                    firstClaimCoords.put(id, new int[]{x, z});
                    firstClaimWorld.put(id, world);
                }
            } catch (Exception e) {
                persistenceBlocked = true;
                plugin.getLogger().warning("Se omitió el registro de vidas '" + key
                        + "' por datos inválidos; se bloqueará el guardado automático para conservar el archivo original: " + e.getMessage());
            }
        }
    }

    public void save() {
        if (persistenceBlocked) {
            plugin.getLogger().severe("Se omitió el guardado de vidas.yml porque la carga detectó datos dañados o inválidos. Corrige o respalda el archivo y reinicia el servidor.");
            return;
        }

        YamlConfiguration yaml = new YamlConfiguration();
        for (UUID id : deaths.keySet()) {
            yaml.set("jugadores." + id + ".muertes", deaths.get(id));
        }
        for (UUID id : bonusLives.keySet()) {
            yaml.set("jugadores." + id + ".vidasExtra", bonusLives.get(id));
        }
        for (UUID id : playtimeMilestonesAwarded.keySet()) {
            yaml.set("jugadores." + id + ".hitosTiempoJugado", playtimeMilestonesAwarded.get(id));
        }
        for (UUID id : firstClaimCoords.keySet()) {
            int[] coords = firstClaimCoords.get(id);
            yaml.set("jugadores." + id + ".primeraProteccion.x", coords[0]);
            yaml.set("jugadores." + id + ".primeraProteccion.z", coords[1]);
            yaml.set("jugadores." + id + ".primeraProteccion.world", firstClaimWorld.get(id));
        }

        try {
            if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
                throw new IOException("No se pudo crear el directorio de datos.");
            }

            File tempFile = new File(plugin.getDataFolder(), "vidas.yml.tmp");
            yaml.save(tempFile);
            try {
                Files.move(tempFile.toPath(), file.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tempFile.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            plugin.getLogger().severe("No se pudo guardar vidas.yml de forma segura: " + e.getMessage());
        }
    }
}

