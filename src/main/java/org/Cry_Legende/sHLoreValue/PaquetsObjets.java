package org.Cry_Legende.sHLoreValue;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemLore;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.logging.Level;

/**
 * Ajoute la ligne de valeur aux objets des deux paquets d'inventaire (une case, toutes les cases d'une fenêtre), sur
 * l'écran du joueur seulement. Les autres paquets repartent sans être décodés. L'écouteur passe le premier (LOWEST) :
 * ceux qui retouchent ensuite les objets voient déjà la ligne.
 * <p>
 * Appelé sur les fils réseau : n'utilise que la table publiée par le plugin (jamais modifiée après publication).
 */
final class PaquetsObjets extends PacketListenerAbstract {

    /** Lignes par type d'objet, et leurs octets (null : format non vérifié, le paquet est décodé en entier). */
    private record Table(Map<ItemType, ItemLore> lignes, Octets octets) {
    }

    private final SHLoreValue plugin;
    // Remplacée d'un bloc à chaque chargement : les fils réseau lisent toujours une table complète
    private volatile Table table = new Table(Map.of(), null);
    // Paquet illisible (version du jeu que packetevents ne suit pas encore) : lignes coupées jusqu'au rechargement
    private volatile boolean coupe;

    PaquetsObjets(SHLoreValue plugin) {
        super(PacketListenerPriority.LOWEST);
        this.plugin = plugin;
    }

    /** Nouvelle table (chargement, rechargement) ; rouvre les lignes coupées après une erreur. Fil principal. */
    void publier(Map<ItemType, ItemLore> lignes) {
        Octets octets = null;
        if (!lignes.isEmpty()) {
            try {
                octets = Octets.creer(lignes);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Vérification du format des paquets d'inventaire impossible", e);
            }
            if (octets == null) {
                plugin.getLogger().warning("Format des paquets d'inventaire inattendu : chaque paquet est décodé en entier.");
            }
        }
        table = new Table(lignes, octets);
        coupe = false;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        PacketTypeCommon type = event.getPacketType();
        boolean uneCase = type == PacketType.Play.Server.SET_SLOT;
        if (!uneCase && type != PacketType.Play.Server.WINDOW_ITEMS || coupe) {
            return;
        }
        Table t = table;
        Map<ItemType, ItemLore> lignes = t.lignes();
        if (lignes.isEmpty() || enCreatif(event)) {
            return;
        }
        // Lecture dans les octets, sauf si un autre écouteur a déjà décodé le paquet : ses changements seront réécrits,
        // la ligne passe alors par lui
        Octets octets = t.octets();
        if (octets != null && event.getLastUsedWrapper() == null) {
            try {
                octets.traiter(event, uneCase);
                return;
            } catch (RuntimeException e) {
                // Rien n'est encore écrit dans le paquet : il est décodé en entier ci-dessous, et les suivants aussi
                if (table == t) {
                    table = new Table(lignes, null);
                    plugin.getLogger().log(Level.WARNING, "Paquet " + type.getName() + " lu autrement que prévu : "
                            + "chaque paquet est décodé en entier jusqu'au prochain /shlorevalue reload.", e);
                }
            }
        }
        try {
            boolean change = false;
            if (uneCase) {
                change = ajouter(new WrapperPlayServerSetSlot(event).getItem(), lignes);
            } else {
                for (ItemStack item : new WrapperPlayServerWindowItems(event).getItems()) {
                    change |= ajouter(item, lignes);
                }
            }
            if (change) {
                event.markForReEncode(true);
            }
        } catch (RuntimeException e) {
            if (!coupe) {
                coupe = true;
                plugin.getLogger().log(Level.SEVERE, "Paquet " + type.getName() + " illisible : lignes de valeur coupées "
                        + "jusqu'au prochain /shlorevalue reload.", e);
            }
        }
    }

    /**
     * Joueur en créatif : rien n'est ajouté. En créatif, le client renvoie au serveur les objets tels qu'il les voit
     * (inventaire du mode créatif) : la ligne ajoutée à l'écran deviendrait une vraie ligne de l'objet.
     */
    private static boolean enCreatif(PacketSendEvent event) {
        Object joueur = event.getPlayer();
        return joueur instanceof Player p && p.getGameMode() == GameMode.CREATIVE;
    }

    /**
     * Ajoute la ligne à un objet qui a une valeur et aucune description (un objet qui en a déjà une n'est pas touché).
     *
     * @return true si l'objet du paquet a changé
     */
    static boolean ajouter(ItemStack item, Map<ItemType, ItemLore> lignes) {
        if (item == null || item.isEmpty()) {
            return false;
        }
        ItemLore ligne = lignes.get(item.getType());
        if (ligne == null) {
            return false;
        }
        ItemLore lore = item.getComponentOr(ComponentTypes.LORE, null);
        if (lore != null && !lore.getLines().isEmpty()) {
            return false;
        }
        item.setComponent(ComponentTypes.LORE, ligne);
        return true;
    }
}
