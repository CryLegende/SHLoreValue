package org.Cry_Legende.sHLoreValue;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.ProtocolManager;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketEvent;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.Material;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

public class SHLoreValue extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final String PERMISSION_RELOAD = "shlorevalue.admin.reload";
    private static final String MESSAGES_FILE = "messages.yml";

    // Table optimisée : contient directement la ligne de lore finale pour chaque matériau. Elle n'est jamais modifiée
    // après sa publication : un reload en construit une nouvelle et l'échange d'un coup, les threads de paquets
    // lisent toujours une table complète.
    private volatile Map<Material, String> cachedLoreLines = Map.of();
    private volatile YamlConfiguration messages = new YamlConfiguration();
    private ProtocolManager protocolManager;
    // Ligne de lore telle que le client la voit, valeur quelconque : un objet qui la porte en vrai l'a reçue d'un
    // client en créatif (il renvoie les objets tels qu'il les affiche)
    private volatile Pattern bakedLine;
    private ConversionObjets conversion;

    @Override
    public void onEnable() {
        // config.yml et messages.yml, complétés par les options nouvelles du jar
        YamlConfiguration config;
        try {
            config = FichierConfig.charger(this, "config.yml");
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("config.yml illisible, réglages du jar utilisés : " + e.getMessage());
            config = jarFile("config.yml");
        }
        try {
            messages = FichierConfig.charger(this, MESSAGES_FILE);
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("messages.yml illisible, textes du jar utilisés : " + e.getMessage());
            messages = jarFile(MESSAGES_FILE);
        }
        loadConfigValues(config); // Charge la config et pré-calcule les lores
        startConversion();

        protocolManager = ProtocolLibrary.getProtocolManager();
        setupPacketListeners();
        getServer().getPluginManager().registerEvents(this, this);

        PluginCommand command = getCommand("shlorevalue");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        }

    }

    @Override
    public void onDisable() {
        if (conversion != null) {
            conversion.arreter();
            conversion = null;
        }
    }

    /**
     * Objets qui portent la ligne en vrai (lore d'une seule ligne au format de lore-text) : la ligne est retirée, ils
     * redeviennent l'objet normal et s'empilent avec les autres. Matières suivies : celles qui ont une valeur.
     */
    private void startConversion() {
        if (conversion != null) {
            conversion.arreter();
        }
        conversion = new ConversionObjets(this, cachedLoreLines.keySet(), (objet, porteur) -> withoutBakedLine(objet));
    }

    private ItemStack withoutBakedLine(ItemStack item) {
        Pattern pattern = bakedLine;
        if (pattern == null || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        List<Component> lore = meta.hasLore() ? meta.lore() : null;
        if (lore == null || lore.size() != 1
                || !pattern.matcher(PlainTextComponentSerializer.plainText().serialize(lore.get(0)).strip()).matches()) {
            return null;
        }
        meta.lore(null);
        item.setItemMeta(meta);
        return item;
    }

    /** Ligne de lore-text sans couleurs, %value% pour n'importe quel nombre ; null sans %value%. */
    private static Pattern bakedLinePattern(String loreText) {
        if (loreText == null) {
            return null;
        }
        String plain = ChatColor.stripColor(ChatColor.translateAlternateColorCodes('&', loreText)).strip();
        int at = plain.indexOf("%value%");
        if (at < 0) {
            return null;
        }
        return Pattern.compile(Pattern.quote(plain.substring(0, at)) + "-?[0-9][0-9.,]*(?:E-?[0-9]+)?"
                + Pattern.quote(plain.substring(at + "%value%".length())));
    }

    /**
     * Charge les valeurs depuis le fichier de SuperiorSkyblock2 et les pré-calcule.
     */
    private void loadConfigValues(FileConfiguration config) {
        String loreTextFormat = config.getString("lore-text");
        bakedLine = bakedLinePattern(loreTextFormat);
        String ssb2ValuesPath = config.getString("superior-skyblock-values-path");

        File ssbValuesFile = ssbFile(ssb2ValuesPath);
        if (!ssbValuesFile.exists()) {
            getLogger().severe("Fichier de valeurs de SSB2 non trouvé : " + ssbValuesFile.getAbsolutePath());
            cachedLoreLines = Map.of();
            return;
        }

        FileConfiguration ssbConfig = YamlConfiguration.loadConfiguration(ssbValuesFile);
        cachedLoreLines = buildTable(loreTextFormat, ssbConfig);
        getLogger().info("Chargé " + cachedLoreLines.size() + " valeurs de blocs depuis le fichier de SuperiorSkyblock2.");
    }

    private File ssbFile(String path) {
        File serverRootFolder = this.getDataFolder().getParentFile().getParentFile();
        return new File(serverRootFolder, path);
    }

    private Map<Material, String> buildTable(String loreTextFormat, FileConfiguration ssbConfig) {
        Map<Material, String> table = new EnumMap<>(Material.class);
        for (String key : ssbConfig.getKeys(false)) {
            // Nom du jeu (STONE, stone ou minecraft:stone). Les blocs qu'un autre plugin ajoute à SuperiorSkyblock2
            // (BDC:...) n'ont pas d'objet du jeu à qui donner la ligne : laissés de côté sans avertissement
            if (blocAutrePlugin(key)) {
                continue;
            }
            Material material = NomsJeu.materiau(key, null, null);
            if (material == null) {
                getLogger().warning("Matériau '" + key + "' ignoré (invalide).");
                continue;
            }

            if (ssbConfig.isDouble(key) || ssbConfig.isInt(key)) {
                double value = ssbConfig.getDouble(key, 0.0);

                if (value > 0) {
                    // On formate et pré-calcule la ligne de lore directement
                    String formattedValue = (value % 1 == 0) ? String.valueOf((int) value) : String.valueOf(value);
                    table.put(material, ChatColor.translateAlternateColorCodes('&', loreTextFormat.replace("%value%", formattedValue)));
                }
            }
        }
        return Collections.unmodifiableMap(table);
    }

    /** Clé « PLUGIN:BLOC » d'un bloc ajouté par un autre plugin ; « minecraft:stone » reste un nom du jeu. */
    static boolean blocAutrePlugin(String key) {
        int deuxPoints = key.indexOf(':');
        return deuxPoints > 0 && !key.substring(0, deuxPoints).equalsIgnoreCase("minecraft");
    }

    /**
     * Relit config.yml, messages.yml et le fichier de valeurs de SuperiorSkyblock2, puis remplace la table de lores.
     * Si l'un des trois est absent ou invalide, rien n'est appliqué : l'ancienne table reste en place et le message
     * donne le fichier et l'erreur.
     */
    private void reloadAll(CommandSender sender) {
        YamlConfiguration newConfig;
        YamlConfiguration newMessages;
        YamlConfiguration ssbConfig = new YamlConfiguration();
        String current = "config.yml";
        try {
            newConfig = FichierConfig.charger(this, current);
            current = MESSAGES_FILE;
            newMessages = FichierConfig.charger(this, current);
            // Le chemin de SSB2 est celui du nouveau config.yml, avec le défaut du jar si la clé manque
            String path = newConfig.getString("superior-skyblock-values-path");
            File ssbValuesFile = ssbFile(path);
            current = path;
            if (!ssbValuesFile.isFile()) {
                throw new IOException("fichier introuvable");
            }
            ssbConfig.load(ssbValuesFile);
        } catch (IOException | InvalidConfigurationException e) {
            // L'erreur du lecteur YAML, sans le nom du fichier ajouté par FichierConfig
            Exception source = e.getCause() instanceof InvalidConfigurationException cause ? cause : e;
            getLogger().severe("Rechargement annulé, " + current + " : " + source.getMessage());
            sender.sendMessage(message("reload-failed").replace("%file%", current).replace("%error%", firstLine(source)));
            return;
        }

        messages = newMessages;
        Map<Material, String> table = buildTable(newConfig.getString("lore-text"), ssbConfig);
        cachedLoreLines = table;
        bakedLine = bakedLinePattern(newConfig.getString("lore-text"));
        startConversion();
        getLogger().info("Rechargé : " + table.size() + " valeurs de blocs (" + sender.getName() + ").");
        sender.sendMessage(message("reloaded").replace("%count%", String.valueOf(table.size())));
    }

    private static String firstLine(Exception e) {
        String text = String.valueOf(e.getMessage()).strip();
        int end = text.indexOf('\n');
        String line = end < 0 ? text : text.substring(0, end).strip();
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }

    /** Contenu d'un fichier du jar, pour démarrer quand celui du serveur est illisible. */
    private YamlConfiguration jarFile(String name) {
        try (Reader in = new InputStreamReader(getResource(name), StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(in);
        } catch (IOException | RuntimeException e) {
            getLogger().warning(name + " du jar illisible : " + e.getMessage());
            return new YamlConfiguration();
        }
    }

    /** Texte de messages.yml ; une clé absente du fichier du serveur reprend le texte du jar. */
    private String message(String key) {
        String text = messages.getString(key);
        return ChatColor.translateAlternateColorCodes('&', text != null ? text : key);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        boolean canReload = sender.hasPermission(PERMISSION_RELOAD);
        if (args.length == 1 && args[0].equalsIgnoreCase("reload") && canReload) {
            reloadAll(sender);
            return true;
        }
        if (!canReload) {
            sender.sendMessage(message("no-permission"));
            return true;
        }
        sender.sendMessage(message("usage"));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1 && sender.hasPermission(PERMISSION_RELOAD) && "reload".startsWith(args[0].toLowerCase(Locale.ROOT))) {
            return List.of("reload");
        }
        return List.of();
    }

    /**
     * Met en place les listeners de paquets pour modifier les items envoyés au client.
     * La partie qui gérait le retrait du lore a été supprimée.
     */
    private void setupPacketListeners() {
        protocolManager.addPacketListener(new PacketAdapter(this,
            ListenerPriority.NORMAL,
            PacketType.Play.Server.SET_SLOT,
            PacketType.Play.Server.WINDOW_ITEMS) {
            @Override
            public void onPacketSending(PacketEvent event) {
                if (event.getPacketType() == PacketType.Play.Server.SET_SLOT) {
                    modifyItemPacket(event);
                } else if (event.getPacketType() == PacketType.Play.Server.WINDOW_ITEMS) {
                    modifyWindowItemsPacket(event);
                }
            }
        });
    }

    /**
     * Joueur en créatif : rien n'est ajouté. En créatif, le client renvoie au serveur les objets tels qu'il les voit
     * (inventaire du mode créatif) : la ligne ajoutée à l'écran deviendrait une vraie ligne de l'objet.
     */
    private static boolean enCreatif(PacketEvent event) {
        Player joueur = event.getPlayer();
        return joueur != null && joueur.getGameMode() == GameMode.CREATIVE;
    }

    /**
     * En passant en créatif (ou en en sortant), l'inventaire est renvoyé au tick suivant : les objets déjà affichés avec
     * la ligne la perdent avant que le client puisse les renvoyer, et la retrouvent à la sortie du créatif.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void changementDeMode(PlayerGameModeChangeEvent event) {
        if (event.getNewGameMode() != GameMode.CREATIVE && event.getPlayer().getGameMode() != GameMode.CREATIVE) {
            return;
        }
        Player joueur = event.getPlayer();
        getServer().getScheduler().runTask(this, () -> {
            if (joueur.isOnline()) {
                joueur.updateInventory();
            }
        });
    }

    private void modifyItemPacket(PacketEvent event) {
        if (enCreatif(event)) {
            return;
        }
        Map<Material, String> table = cachedLoreLines;
        PacketContainer packet = event.getPacket();
        ItemStack item = packet.getItemModifier().read(0);

        // On ne traite que les items qui ont une valeur dans notre cache
        if (item != null && table.containsKey(item.getType())) {
            ItemStack clone = item.clone(); // On clone pour ne pas modifier l'item serveur
            if (addClientSideLore(clone, table)) { // Si l'ajout de lore a réussi...
                packet.getItemModifier().write(0, clone); // ...on envoie le clone modifié au client.
            }
        }
    }

    private void modifyWindowItemsPacket(PacketEvent event) {
        if (enCreatif(event)) {
            return;
        }
        Map<Material, String> table = cachedLoreLines;
        PacketContainer packet = event.getPacket();
        // Le paquet WINDOW_ITEMS utilise une List, contrairement à SET_SLOT.
        // ProtocolLib gère cette différence via les modifiers (getItemListModifier vs getItemModifier).
        List<ItemStack> items = packet.getItemListModifier().read(0);
        List<ItemStack> modifiedItems = new ArrayList<>(items.size());
        boolean changed = false;

        for (ItemStack item : items) {
            if (item != null && table.containsKey(item.getType())) {
                ItemStack clone = item.clone();
                if (addClientSideLore(clone, table)) {
                    modifiedItems.add(clone);
                    changed = true;
                } else {
                    modifiedItems.add(item); // Ajoute l'original si pas de modif
                }
            } else {
                modifiedItems.add(item);
            }
        }

        if (changed) {
            packet.getItemListModifier().write(0, modifiedItems);
        }
    }

    /**
     * LOGIQUE PRINCIPALE SIMPLIFIÉE
     * Ajoute le lore à un item SEULEMENT s'il n'a pas déjà de lore.
     *
     * @param item L'item (un clone) à modifier.
     * @param table La table de lores en vigueur pour ce paquet.
     * @return true si l'item a été modifié, false sinon.
     */
    private boolean addClientSideLore(ItemStack item, Map<Material, String> table) {
        ItemMeta meta = item.getItemMeta();

        // RÈGLE SIMPLE : Si l'item a DÉJÀ un lore (n'importe lequel), on ne touche à rien.
        if (meta != null && meta.hasLore()) {
            return false;
        }

        // L'item n'a pas de lore, on peut ajouter le nôtre.
        String lineToAdd = table.get(item.getType());

        // Si meta est null (cas d'un item de base sans aucune donnée), on le crée.
        if (meta == null) {
            meta = getServer().getItemFactory().getItemMeta(item.getType());
            if (meta == null) return false; // Ne devrait pas arriver pour les items normaux
        }

        List<String> newLoreList = new ArrayList<>(1);
        newLoreList.add(lineToAdd);

        meta.setLore(newLoreList);
        item.setItemMeta(meta);

        return true; // L'item a été modifié avec succès.
    }
}
