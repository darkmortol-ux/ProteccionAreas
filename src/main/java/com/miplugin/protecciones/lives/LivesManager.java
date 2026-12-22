package com.miplugin.protecciones.lives;

import com.miplugin.protecciones.persistence.YamlIntegrity;
import com.miplugin.protecciones.persistence.BackupRecovery;
import com.miplugin.protecciones.persistence.PersistenceValidation;
import com.miplugin.protecciones.ProteccionesPlugin;
import org.bukkit.Location;
import org.bukkit.Statistic;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class LivesManager {

    private final ProteccionesPlugin plugin;
    private final File file;
    private boolean loadedSuccessfully = false;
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
        long remaining = (long) getStartingLives() + getBonusLives(player) - getDeaths(player);
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, remaining));
    }

    public boolean isRaided(UUID player) {
        return getRemainingLives(player) <= 0;
    }

    /** Suma (o resta, si amount es negativo) vidas extra permanentes a un jugador. */
    public boolean addBonusLives(UUID player, int amount) {
        if (player == null || amount == 0 || !loadedSuccessfully) return false;
        Integer previous = bonusLives.get(player);
        long updated = (long) getBonusLives(player) + amount;
        if (updated < -1_000_000L || updated > 1_000_000L) return false;
        bonusLives.put(player, (int) updated);
        if (save()) return true;
        if (previous == null) bonusLives.remove(player); else bonusLives.put(player, previous);
        return false;
    }

    public enum DeathRegistrationResult {
        SAVED,
        RAIDED,
        FAILED
    }

    /** Registra una muerte e informa explícitamente si la persistencia falló. */
    public DeathRegistrationResult registerDeath(UUID player) {
        if (player == null || !loadedSuccessfully) return DeathRegistrationResult.FAILED;
        int before = getRemainingLives(player);
        Integer previous = deaths.get(player);
        deaths.put(player, Math.min(1_000_000, getDeaths(player) + 1));
        if (!save()) {
            if (previous == null) deaths.remove(player); else deaths.put(player, previous);
            return DeathRegistrationResult.FAILED;
        }
        int after = getRemainingLives(player);
        return before > 0 && after <= 0
                ? DeathRegistrationResult.RAIDED
                : DeathRegistrationResult.SAVED;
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
        long daysPlayed = ticksPlayed / 24000L;
        int milestonesEarned = (int) Math.min(1_000_000L, daysPlayed / intervalDays);

        UUID id = player.getUniqueId();
        int alreadyAwarded = playtimeMilestonesAwarded.getOrDefault(id, 0);
        if (milestonesEarned <= alreadyAwarded) return 0;

        int newLives = milestonesEarned - alreadyAwarded;
        Integer previousBonus = bonusLives.get(id);
        long updatedBonus = (long) getBonusLives(id) + newLives;
        if (updatedBonus > 1_000_000L) return 0;

        // Persistir el hito y las vidas en una sola escritura. Si falla, revertir
        // ambos valores para que el hito pueda reintentarse sin perder ni duplicar vidas.
        playtimeMilestonesAwarded.put(id, milestonesEarned);
        bonusLives.put(id, (int) updatedBonus);
        if (!save()) {
            if (alreadyAwarded == 0) playtimeMilestonesAwarded.remove(id);
            else playtimeMilestonesAwarded.put(id, alreadyAwarded);
            if (previousBonus == null) bonusLives.remove(id);
            else bonusLives.put(id, previousBonus);
            return 0;
        }
        return newLives;
    }

    /** Registra la ubicación de la PRIMERA protección que el jugador haya creado en su vida (no se sobreescribe). */
    public void registerFirstClaimIfAbsent(UUID player, Location loc) {
        if (player == null || loc == null || loc.getWorld() == null
                || firstClaimCoords.containsKey(player) || !loadedSuccessfully) return;
        firstClaimCoords.put(player, new int[]{loc.getBlockX(), loc.getBlockZ()});
        firstClaimWorld.put(player, loc.getWorld().getName());
        if (!save()) {
            firstClaimCoords.remove(player);
            firstClaimWorld.remove(player);
        }
    }

    public int[] getFirstClaimCoords(UUID player) {
        return firstClaimCoords.get(player);
    }

    private void recoverBackupIfPrimaryUnreadable(String rootKey, String backupName) {
        if (!file.exists()) return;
        try {
            if (BackupRecovery.hasSemanticallyValidBackup(file, rootKey)) return;
            File backup = new File(plugin.getDataFolder(), backupName);
            if (!BackupRecovery.restore(file, backup, rootKey)) {
                plugin.getLogger().severe("No se pudo validar el respaldo " + backupName
                        + ". Se conserva el archivo principal sin modificar.");
                return;
            }
            plugin.getLogger().warning("Se recuperó " + file.getName() + " desde " + backupName
                    + "; el original se conservó como " + file.getName() + ".corrupt");
        } catch (IOException | InvalidConfigurationException ex) {
            plugin.getLogger().severe("Falló la recuperación de " + file.getName()
                    + ". Se conserva el archivo principal: " + ex.getMessage());
        }
    }

    public void load() {
        // Recuperación conservadora: solo sustituir el principal si el respaldo es YAML legible
        // y contiene la estructura raíz esperada. El original se conserva como .corrupt.
        recoverBackupIfPrimaryUnreadable("jugadores", "vidas.yml.bak");
        deaths.clear();
        bonusLives.clear();
        playtimeMilestonesAwarded.clear();
        firstClaimCoords.clear();
        firstClaimWorld.clear();
        loadedSuccessfully = false;

        if (!file.exists()) {
            loadedSuccessfully = true;
            return;
        }

        YamlConfiguration yaml = new YamlConfiguration();
        try {
            // load() throws on malformed YAML; loadConfiguration() silently returns empty data.
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException ex) {
            throw new IllegalStateException(
                    "No se pudo leer vidas.yml. Se conserva el archivo original y se cancela el inicio para evitar pérdida de vidas.",
                    ex);
        }

        var section = yaml.getConfigurationSection("jugadores");
        if (section == null && !yaml.getKeys(false).isEmpty()) {
            throw new IllegalStateException("vidas.yml no contiene una sección 'jugadores' válida. No se sobrescribirá.");
        }

        if (section != null) {
            for (String key : section.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    int deathCount = section.getInt(key + ".muertes", 0);
                    int bonus = section.getInt(key + ".vidasExtra", 0);
                    int milestones = section.getInt(key + ".hitosTiempoJugado", 0);
                    if (!PersistenceValidation.isValidLivesRecord(deathCount, bonus, milestones)) {
                        throw new IllegalArgumentException("valores numéricos fuera de rango");
                    }
                    deaths.put(id, deathCount);
                    bonusLives.put(id, bonus);
                    playtimeMilestonesAwarded.put(id, milestones);

                    if (section.isSet(key + ".primeraProteccion.x")
                            || section.isSet(key + ".primeraProteccion.z")) {
                        if (!section.isSet(key + ".primeraProteccion.x")
                                || !section.isSet(key + ".primeraProteccion.z")) {
                            throw new IllegalArgumentException("coordenadas incompletas");
                        }
                        int x = section.getInt(key + ".primeraProteccion.x");
                        int z = section.getInt(key + ".primeraProteccion.z");
                        String world = section.getString(key + ".primeraProteccion.world");
                        if (world == null || world.isBlank()
                                || Math.abs((long) x) > 29_999_984L
                                || Math.abs((long) z) > 29_999_984L) {
                            throw new IllegalArgumentException("ubicación de primera protección inválida");
                        }
                        firstClaimCoords.put(id, new int[]{x, z});
                        firstClaimWorld.put(id, world);
                    }
                } catch (Exception ex) {
                    deaths.clear();
                    bonusLives.clear();
                    playtimeMilestonesAwarded.clear();
                    firstClaimCoords.clear();
                    firstClaimWorld.clear();
                    throw new IllegalStateException(
                            "Registro de vidas inválido para '" + key + "'. Se cancela la carga para no sobrescribir datos.",
                            ex);
                }
            }
        }
        loadedSuccessfully = true;
        plugin.getLogger().info("Se cargaron los datos de vidas de " + deaths.size() + " jugadores.");
    }

    public boolean save() {
        if (!loadedSuccessfully) {
            plugin.getLogger().severe("Se omitió guardar vidas.yml porque la carga no terminó correctamente. Se conserva el archivo original.");
            return false;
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

        File tempFile = new File(plugin.getDataFolder(), "vidas.yml.tmp");
        File backupTemp = new File(plugin.getDataFolder(), "vidas.yml.bak.tmp");
        try {
            if (!plugin.getDataFolder().exists() && !plugin.getDataFolder().mkdirs()) {
                throw new IOException("No se pudo crear el directorio de datos.");
            }

            // Escribir y validar el temporal antes de sustituir los datos actuales.
            yaml.save(tempFile);
            YamlConfiguration verification = new YamlConfiguration();
            verification.load(tempFile);
            var verifiedPlayers = verification.getConfigurationSection("jugadores");
            boolean hasData = !deaths.isEmpty() || !bonusLives.isEmpty()
                    || !playtimeMilestonesAwarded.isEmpty() || !firstClaimCoords.isEmpty();
            java.util.Set<UUID> expectedPlayerIds = new java.util.HashSet<>();
            expectedPlayerIds.addAll(deaths.keySet());
            expectedPlayerIds.addAll(bonusLives.keySet());
            expectedPlayerIds.addAll(playtimeMilestonesAwarded.keySet());
            expectedPlayerIds.addAll(firstClaimCoords.keySet());
            int expectedPlayers = expectedPlayerIds.size();
            if ((verifiedPlayers == null && hasData)
                    || (verifiedPlayers != null && verifiedPlayers.getKeys(false).size() != expectedPlayers)) {
                throw new IOException("La verificación del archivo temporal de vidas falló.");
            }

            // Preparar el respaldo aparte; nunca sustituir un respaldo válido con una copia parcial.
            if (file.exists()) {
                YamlConfiguration current = new YamlConfiguration();
                current.load(file);
                if (!current.getKeys(false).isEmpty()
                        && current.getConfigurationSection("jugadores") == null) {
                    throw new IOException("El archivo actual de vidas no es válido; se conserva el respaldo existente.");
                }
                Files.copy(file.toPath(), backupTemp.toPath(), StandardCopyOption.REPLACE_EXISTING);
                YamlConfiguration backupCheck = new YamlConfiguration();
                backupCheck.load(backupTemp);
                if (!backupCheck.getKeys(false).isEmpty()
                        && backupCheck.getConfigurationSection("jugadores") == null) {
                    throw new IOException("No se pudo validar el respaldo temporal de vidas.");
                }
                moveReplacing(backupTemp, new File(plugin.getDataFolder(), "vidas.yml.bak"));
            }

            moveReplacing(tempFile, file);
            return true;
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe("No se pudo guardar vidas.yml de forma segura: " + e.getMessage());
            return false;
        } finally {
            try { Files.deleteIfExists(tempFile.toPath()); } catch (IOException ignored) { }
            try { Files.deleteIfExists(backupTemp.toPath()); } catch (IOException ignored) { }
        }
    }

    private void moveReplacing(File source, File target) throws IOException {
        try {
            Files.move(source.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
