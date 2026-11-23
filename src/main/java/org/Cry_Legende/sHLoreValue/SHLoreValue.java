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
import org.bukkit.configuration.ConfigurationSection;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.*;

public class SHLoreValue extends JavaPlugin implements CommandExecutor, TabCompleter {

    private static final String PERMISSION_RELOAD = "shlorevalue.admin.reload";
    private static final String MESSAGES_FILE = "messages.yml";
    private static final String DEFAULT_LORE = "&8%value% Niv. d'île";
    private static final String DEFAULT_SSB2_PATH = "plugins/SuperiorSkyblock2/block-values/levels.yml";
    private static final String DEFAULT_SHOPS_PATH = "plugins/ShopGUIPlus/shops";
    private static final String DEFAULT_SELL = "&8%price% SHC à la revente";
    private static final String DEFAULT_SELL_STACK = "&8%price% SHC à la revente &8(%total% les %amount%)";

    /** Prix de revente (ShopGUIPlus) : prix d'un objet seul et formats de ligne, échangés d'un coup comme la table. */
    private record SellTable(Map<Material, Double> prices, String unitLine, String stackLine, String pattern) {
        static final SellTable EMPTY = new SellTable(Map.of(), "", "", "#,##0.##");
    }

    // Table optimisée : contient directement la ligne de lore finale pour chaque matériau. Elle n'est jamais modifiée
    // après sa publication : un reload en construit une nouvelle et l'échange d'un coup, les threads de paquets
    // lisent toujours une table complète.
    private volatile Map<Material, String> cachedLoreLines = Map.of();
    private volatile SellTable sellTable = SellTable.EMPTY;
    // DecimalFormat n'est pas sûr entre threads : un par thread de paquets
    private final ThreadLocal<DecimalFormat> formats = new ThreadLocal<>();
    private volatile YamlConfiguration messages = new YamlConfiguration();
    private ProtocolManager protocolManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), MESSAGES_FILE).exists()) {
            saveResource(MESSAGES_FILE, false);
        }
        messages = withDefaults(YamlConfiguration.loadConfiguration(new File(getDataFolder(), MESSAGES_FILE)));
        loadConfigValues(); // Charge la config et pré-calcule les lores

        protocolManager = ProtocolLibrary.getProtocolManager();
        setupPacketListeners();

        PluginCommand command = getCommand("shlorevalue");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        }

    }

    /**
     * Charge les valeurs depuis le fichier de SuperiorSkyblock2 et les pré-calcule.
     */
    private void loadConfigValues() {
        FileConfiguration config = getConfig();
        String loreTextFormat = config.getString("lore-text", DEFAULT_LORE);
        String ssb2ValuesPath = config.getString("superior-skyblock-values-path", DEFAULT_SSB2_PATH);

        File ssbValuesFile = ssbFile(ssb2ValuesPath);
        if (!ssbValuesFile.exists()) {
            getLogger().severe("Fichier de valeurs de SSB2 non trouvé : " + ssbValuesFile.getAbsolutePath());
            cachedLoreLines = Map.of();
            return;
        }

        FileConfiguration ssbConfig = YamlConfiguration.loadConfiguration(ssbValuesFile);
        cachedLoreLines = buildTable(loreTextFormat, ssbConfig);
        sellTable = buildSellTable(config);
        getLogger().info("Chargé " + cachedLoreLines.size() + " valeurs de blocs et " + sellTable.prices().size()
                + " prix de revente.");
    }

    /**
     * Prix de revente lus dans les boutiques de ShopGUIPlus (sellPrice / quantity) : seulement les objets simples
     * (type item, sans nom, lore, enchantements ni données), le seul cas où ShopGUIPlus reprend l'objet d'un joueur.
     * Plusieurs lignes pour un même matériau : le meilleur prix.
     */
    private SellTable buildSellTable(FileConfiguration config) {
        if (!config.getBoolean("sell-lore-enabled", true)) {
            return SellTable.EMPTY;
        }
        File dir = ssbFile(config.getString("shopguiplus-shops-path", DEFAULT_SHOPS_PATH));
        File[] files = dir.listFiles((d, name) -> name.endsWith(".yml"));
        Map<Material, Double> prices = new EnumMap<>(Material.class);
        if (files == null) {
            getLogger().warning("Dossier des boutiques de ShopGUIPlus introuvable : " + dir.getAbsolutePath());
        } else {
            for (File f : files) {
                YamlConfiguration shopFile = YamlConfiguration.loadConfiguration(f);
                for (String shopId : shopFile.getKeys(false)) {
                    ConfigurationSection items = shopFile.getConfigurationSection(shopId + ".items");
                    if (items == null) {
                        continue;
                    }
                    for (String id : items.getKeys(false)) {
                        ConfigurationSection it = items.getConfigurationSection(id);
                        if (it == null || !"item".equalsIgnoreCase(it.getString("type", "item"))) {
                            continue;
                        }
                        ConfigurationSection item = it.getConfigurationSection("item");
                        double sell = it.getDouble("sellPrice", -1);
                        if (item == null || sell <= 0 || isCustom(item)) {
                            continue;
                        }
                        Material mat = Material.matchMaterial(item.getString("material", ""));
                        if (mat == null) {
                            continue;
                        }
                        int quantity = Math.max(1, item.getInt("quantity", 1));
                        prices.merge(mat, sell / quantity, Math::max);
                    }
                }
            }
        }
        return new SellTable(Collections.unmodifiableMap(prices),
                ChatColor.translateAlternateColorCodes('&', config.getString("sell-lore-text", DEFAULT_SELL)),
                ChatColor.translateAlternateColorCodes('&', config.getString("sell-lore-stack-text", DEFAULT_SELL_STACK)),
                config.getString("price-format", "#,##0.##"));
    }

    private static boolean isCustom(ConfigurationSection item) {
        for (String k : List.of("name", "lore", "enchantments", "nbt", "customModelData", "potion", "skull", "flags",
                "components", "itemName", "model")) {
            if (item.contains(k)) {
                return true;
            }
        }
        return false;
    }

    private File ssbFile(String path) {
        File serverRootFolder = this.getDataFolder().getParentFile().getParentFile();
        return new File(serverRootFolder, path);
    }

    private Map<Material, String> buildTable(String loreTextFormat, FileConfiguration ssbConfig) {
        Map<Material, String> table = new EnumMap<>(Material.class);
        for (String key : ssbConfig.getKeys(false)) {
            try {
                Material material = Material.valueOf(key.toUpperCase());

                if (ssbConfig.isDouble(key) || ssbConfig.isInt(key)) {
                    double value = ssbConfig.getDouble(key, 0.0);

                    if (value > 0) {
                        // On formate et pré-calcule la ligne de lore directement
                        String formattedValue = (value % 1 == 0) ? String.valueOf((int) value) : String.valueOf(value);
                        table.put(material, ChatColor.translateAlternateColorCodes('&', loreTextFormat.replace("%value%", formattedValue)));
                    }
                }
            } catch (IllegalArgumentException ex) {
                getLogger().warning("Matériau '" + key + "' ignoré (invalide).");
            }
        }
        return Collections.unmodifiableMap(table);
    }

    /**
     * Relit config.yml, messages.yml et le fichier de valeurs de SuperiorSkyblock2, puis remplace la table de lores.
     * Si l'un des trois est absent ou invalide, rien n'est appliqué : l'ancienne table reste en place et le message
     * donne le fichier et l'erreur.
     */
    private void reloadAll(CommandSender sender) {
        File configFile = new File(getDataFolder(), "config.yml");
        YamlConfiguration newConfig = new YamlConfiguration();
        YamlConfiguration newMessages = new YamlConfiguration();
        YamlConfiguration ssbConfig = new YamlConfiguration();
        String current = "config.yml";
        try {
            newConfig.load(configFile);
            current = MESSAGES_FILE;
            newMessages.load(new File(getDataFolder(), MESSAGES_FILE));
            // Le chemin de SSB2 est celui du nouveau config.yml, avec le défaut du jar si la clé manque
            String path = newConfig.getString("superior-skyblock-values-path", DEFAULT_SSB2_PATH);
            File ssbValuesFile = ssbFile(path);
            current = path;
            if (!ssbValuesFile.isFile()) {
                throw new IOException("fichier introuvable");
            }
            ssbConfig.load(ssbValuesFile);
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("Rechargement annulé, " + current + " : " + e.getMessage());
            sender.sendMessage(message("reload-failed").replace("%file%", current).replace("%error%", firstLine(e)));
            return;
        }

        reloadConfig();
        messages = withDefaults(newMessages);
        Map<Material, String> table = buildTable(newConfig.getString("lore-text", DEFAULT_LORE), ssbConfig);
        cachedLoreLines = table;
        sellTable = buildSellTable(newConfig);
        getLogger().info("Rechargé : " + table.size() + " valeurs de blocs, " + sellTable.prices().size()
                + " prix de revente (" + sender.getName() + ").");
        sender.sendMessage(message("reloaded").replace("%count%", String.valueOf(table.size())));
    }

    private static String firstLine(Exception e) {
        String text = String.valueOf(e.getMessage()).strip();
        int end = text.indexOf('\n');
        String line = end < 0 ? text : text.substring(0, end).strip();
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }

    /** Les clés absentes du messages.yml du serveur reprennent le texte du jar. */
    private YamlConfiguration withDefaults(YamlConfiguration loaded) {
        try (Reader defaults = new InputStreamReader(getResource(MESSAGES_FILE), StandardCharsets.UTF_8)) {
            loaded.setDefaults(YamlConfiguration.loadConfiguration(defaults));
        } catch (IOException | RuntimeException e) {
            getLogger().warning("messages.yml du jar illisible : " + e.getMessage());
        }
        return loaded;
    }

    private String message(String key) {
        return ChatColor.translateAlternateColorCodes('&', messages.getString(key, key));
    }

    private DecimalFormat format(String pattern) {
        DecimalFormat f = formats.get();
        if (f == null || !pattern.equals(f.toPattern())) {
            f = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.ENGLISH));
            formats.set(f);
        }
        return f;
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

    /** Créatif : le client renvoie ses objets tels qu'il les voit, la ligne ajoutée deviendrait un vrai lore. */
    private static boolean skip(PacketEvent event) {
        return event.getPlayer() != null && event.getPlayer().getGameMode() == GameMode.CREATIVE;
    }

    private static boolean wanted(ItemStack item, Map<Material, String> table, SellTable sell) {
        return item != null && (table.containsKey(item.getType()) || sell.prices().containsKey(item.getType()));
    }

    private void modifyItemPacket(PacketEvent event) {
        if (skip(event)) {
            return;
        }
        Map<Material, String> table = cachedLoreLines;
        SellTable sell = sellTable;
        PacketContainer packet = event.getPacket();
        ItemStack item = packet.getItemModifier().read(0);

        // On ne traite que les items qui ont une valeur ou un prix dans nos tables
        if (wanted(item, table, sell)) {
            ItemStack clone = item.clone(); // On clone pour ne pas modifier l'item serveur
            if (addClientSideLore(clone, table, sell)) { // Si l'ajout de lore a réussi...
                packet.getItemModifier().write(0, clone); // ...on envoie le clone modifié au client.
            }
        }
    }

    private void modifyWindowItemsPacket(PacketEvent event) {
        if (skip(event)) {
            return;
        }
        Map<Material, String> table = cachedLoreLines;
        SellTable sell = sellTable;
        PacketContainer packet = event.getPacket();
        // Le paquet WINDOW_ITEMS utilise une List, contrairement à SET_SLOT.
        // ProtocolLib gère cette différence via les modifiers (getItemListModifier vs getItemModifier).
        List<ItemStack> items = packet.getItemListModifier().read(0);
        List<ItemStack> modifiedItems = new ArrayList<>(items.size());
        boolean changed = false;

        for (ItemStack item : items) {
            if (wanted(item, table, sell)) {
                ItemStack clone = item.clone();
                if (addClientSideLore(clone, table, sell)) {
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
    private boolean addClientSideLore(ItemStack item, Map<Material, String> table, SellTable sell) {
        ItemMeta meta = item.getItemMeta();

        // RÈGLE SIMPLE : un item qui a DÉJÀ un lore ou un nom (boutons de menus, objets spéciaux) n'est pas touché.
        if (meta != null && (meta.hasLore() || meta.hasDisplayName() || meta.hasItemName())) {
            return false;
        }

        List<String> lines = new ArrayList<>(2);
        String level = table.get(item.getType());
        if (level != null) {
            lines.add(level);
        }
        Double unit = sell.prices().get(item.getType());
        if (unit != null) {
            DecimalFormat f = format(sell.pattern());
            int amount = item.getAmount();
            lines.add(amount > 1
                    ? sell.stackLine().replace("%price%", f.format(unit)).replace("%total%", f.format(unit * amount))
                        .replace("%amount%", Integer.toString(amount))
                    : sell.unitLine().replace("%price%", f.format(unit)));
        }
        if (lines.isEmpty()) {
            return false;
        }

        // Si meta est null (cas d'un item de base sans aucune donnée), on le crée.
        if (meta == null) {
            meta = getServer().getItemFactory().getItemMeta(item.getType());
            if (meta == null) return false; // Ne devrait pas arriver pour les items normaux
        }

        meta.setLore(lines);
        item.setItemMeta(meta);

        return true; // L'item a été modifié avec succès.
    }
}
