package org.Cry_Legende.sHLoreValue;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import com.github.retrooper.packetevents.netty.buffer.UnpooledByteBufAllocationHelper;
import com.github.retrooper.packetevents.protocol.component.ComponentTypes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemLore;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lecture des deux paquets d'inventaire dans leurs octets, sans les décoder en entier. Un objet sans composant (le cas
 * courant d'un bloc) se lit en quatre nombres et reçoit sa ligne par quelques octets glissés à sa place ; un objet avec
 * composants est décodé seul par packetevents, et réécrit seul s'il faut lui ajouter la ligne. Le reste du paquet n'est
 * ni décodé ni réécrit.
 * <p>
 * Le format est vérifié au chargement contre l'encodage de packetevents : s'il diffère (autre version du jeu),
 * {@link #creer} rend null et l'écouteur décode le paquet entier. Immuable une fois créé : lu par les fils réseau.
 */
final class Octets {

    // Octets d'un objet sans composant : « nombre, objet, 0 composant ajouté, 0 retiré » ; les deux zéros finissent l'objet
    private static final int ZEROS_FINAUX = 2;

    /** Par numéro d'objet du serveur : octets « 1 ajouté, 0 retiré, description, valeur » qui remplacent les deux zéros. */
    private final byte[][] parNumero;
    private final Map<ItemType, ItemLore> lignes;

    private Octets(byte[][] parNumero, Map<ItemType, ItemLore> lignes) {
        this.parNumero = parNumero;
        this.lignes = lignes;
    }

    /**
     * Prépare les octets de chaque ligne et vérifie le format des deux paquets sur des paquets encodés par packetevents.
     *
     * @return null si le format n'est pas celui attendu (le décodage complet prend alors le relais)
     */
    static Octets creer(Map<ItemType, ItemLore> lignes) {
        ServerVersion serveur = PacketEvents.getAPI().getServerManager().getVersion();
        if (serveur.isOlderThan(ServerVersion.V_1_21_2)) {
            return null;
        }
        ItemStack simple = ItemStack.builder().type(ItemTypes.STONE).amount(2).build();
        byte[] sans = encoder(new WrapperPlayServerSetSlot(3, 7, 5, simple));
        if (!formatCase(sans, simple.getType().getId(serveur.toClientVersion()))
                || !formatFenetre(encoder(new WrapperPlayServerWindowItems(3, 7, List.of(simple, ItemStack.EMPTY, simple),
                        ItemStack.EMPTY)))) {
            return null;
        }
        Map<ItemLore, byte[]> parLigne = new HashMap<>();
        int max = 0;
        for (Map.Entry<ItemType, ItemLore> e : lignes.entrySet()) {
            int numero = e.getKey().getId(serveur.toClientVersion());
            if (numero < 0) {
                return null;
            }
            max = Math.max(max, numero);
            byte[] ajout = parLigne.computeIfAbsent(e.getValue(), l -> ajout(sans, l));
            if (ajout == null) {
                return null;
            }
        }
        byte[][] parNumero = new byte[max + 1][];
        for (Map.Entry<ItemType, ItemLore> e : lignes.entrySet()) {
            parNumero[e.getKey().getId(serveur.toClientVersion())] = parLigne.get(e.getValue());
        }
        return new Octets(parNumero, lignes);
    }

    /** Octets qui remplacent les deux zéros finaux d'un objet sans composant pour lui donner cette ligne, ou null. */
    private static byte[] ajout(byte[] sans, ItemLore ligne) {
        ItemStack avec = ItemStack.builder().type(ItemTypes.STONE).amount(2).build();
        avec.setComponent(ComponentTypes.LORE, ligne);
        byte[] encode = encoder(new WrapperPlayServerSetSlot(3, 7, 5, avec));
        int garde = sans.length - ZEROS_FINAUX;
        if (encode.length <= sans.length || !Arrays.equals(encode, 0, garde, sans, 0, garde)) {
            return null;
        }
        return Arrays.copyOfRange(encode, garde, encode.length);
    }

    /** SET_SLOT : fenêtre, état, case (2 octets), puis l'objet, qui finit le paquet. */
    private static boolean formatCase(byte[] p, int numeroPierre) {
        int i = sauter(p, sauter(p, 0)) + 2;
        if (lire(p, i) != 2) {
            return false;
        }
        i = sauter(p, i);
        if (lire(p, i) != numeroPierre) {
            return false;
        }
        i = sauter(p, i);
        return p[i] == 0 && p[i + 1] == 0 && i + ZEROS_FINAUX == p.length;
    }

    /** WINDOW_ITEMS : fenêtre, état, nombre d'objets, les objets (un objet vide = un zéro), puis l'objet tenu. */
    private static boolean formatFenetre(byte[] p) {
        int i = sauter(p, sauter(p, 0));
        if (lire(p, i) != 3) {
            return false;
        }
        i = sauter(p, i);
        for (int k = 0; k < 3; k++) {
            if (lire(p, i) == 0) {
                i = sauter(p, i);
                continue;
            }
            i = sauter(p, sauter(p, i));
            if (p[i] != 0 || p[i + 1] != 0) {
                return false;
            }
            i += ZEROS_FINAUX;
        }
        return i + 1 == p.length && p[i] == 0;
    }

    @SuppressWarnings({"rawtypes"})
    private static byte[] encoder(PacketWrapper paquet) {
        Object tampon = UnpooledByteBufAllocationHelper.buffer();
        try {
            paquet.setBuffer(tampon);
            paquet.write();
            return ByteBufHelper.copyBytes(tampon);
        } finally {
            ByteBufHelper.release(tampon);
        }
    }

    private static int lire(byte[] p, int i) {
        int valeur = 0;
        for (int decalage = 0; decalage < 35; decalage += 7) {
            byte b = p[i++];
            valeur |= (b & 0x7F) << decalage;
            if ((b & 0x80) == 0) {
                return valeur;
            }
        }
        return -1;
    }

    private static int sauter(byte[] p, int i) {
        while ((p[i++] & 0x80) != 0) {
            // octet suivant du même nombre
        }
        return i;
    }

    /**
     * Ajoute la ligne aux objets du paquet qui en ont besoin, directement dans ses octets.
     *
     * @param uneCase SET_SLOT (sinon WINDOW_ITEMS)
     * @return true si le paquet a changé
     */
    @SuppressWarnings({"rawtypes"})
    boolean traiter(PacketSendEvent event, boolean uneCase) {
        Object tampon = event.getByteBuf();
        int debut = ByteBufHelper.readerIndex(tampon);
        int fin = ByteBufHelper.writerIndex(tampon);
        List<int[]> places = null;
        List<byte[]> ajouts = null;
        PacketWrapper lecteur = null;
        try {
            int[] i = {debut};
            sauter(tampon, i, fin);
            sauter(tampon, i, fin);
            int objets;
            if (uneCase) {
                i[0] += 2;
                objets = 1;
            } else {
                objets = lire(tampon, i, fin);
            }
            for (int k = 0; k < objets; k++) {
                int place = i[0];
                if (lire(tampon, i, fin) <= 0) {
                    continue;
                }
                int numero = lire(tampon, i, fin);
                int ajoutes = lire(tampon, i, fin);
                int retires = lire(tampon, i, fin);
                byte[] ajout;
                if (ajoutes == 0 && retires == 0) {
                    ajout = numero < parNumero.length ? parNumero[numero] : null;
                    if (ajout == null) {
                        continue;
                    }
                    place = i[0] - ZEROS_FINAUX;
                } else {
                    // Objet avec composants : décodé seul pour savoir où il finit et s'il a déjà une description
                    if (lecteur == null) {
                        lecteur = new PacketWrapper(event, false);
                    }
                    ByteBufHelper.readerIndex(tampon, place);
                    ItemStack objet = lecteur.readItemStack();
                    i[0] = ByteBufHelper.readerIndex(tampon);
                    if (!PaquetsObjets.ajouter(objet, lignes)) {
                        continue;
                    }
                    ajout = encoder(lecteur, objet);
                }
                if (places == null) {
                    places = new ArrayList<>(4);
                    ajouts = new ArrayList<>(4);
                }
                places.add(new int[]{place, i[0] - place});
                ajouts.add(ajout);
            }
        } finally {
            ByteBufHelper.readerIndex(tampon, debut);
        }
        if (places == null) {
            return false;
        }
        remplacer(tampon, fin, places, ajouts);
        return true;
    }

    /** Objet avec composants réécrit seul, au format du paquet. */
    @SuppressWarnings({"rawtypes"})
    private static byte[] encoder(PacketWrapper modele, ItemStack objet) {
        Object tampon = UnpooledByteBufAllocationHelper.buffer();
        Object garde = modele.getBuffer();
        try {
            modele.setBuffer(tampon);
            modele.writeItemStack(objet);
            return ByteBufHelper.copyBytes(tampon);
        } finally {
            modele.setBuffer(garde);
            ByteBufHelper.release(tampon);
        }
    }

    /** Remplace chaque plage [place, place + longueur) par ses octets ; le reste du paquet est recopié tel quel. */
    private static void remplacer(Object tampon, int fin, List<int[]> places, List<byte[]> ajouts) {
        int premier = places.get(0)[0];
        byte[] reste = new byte[fin - premier];
        ByteBufHelper.getBytes(tampon, premier, reste);
        ByteBufHelper.writerIndex(tampon, premier);
        int curseur = premier;
        for (int k = 0; k < places.size(); k++) {
            int[] plage = places.get(k);
            ByteBufHelper.writeBytes(tampon, reste, curseur - premier, plage[0] - curseur);
            ByteBufHelper.writeBytes(tampon, ajouts.get(k));
            curseur = plage[0] + plage[1];
        }
        ByteBufHelper.writeBytes(tampon, reste, curseur - premier, fin - curseur);
    }

    private static int lire(Object tampon, int[] i, int fin) {
        int valeur = 0;
        for (int decalage = 0; decalage < 35; decalage += 7) {
            if (i[0] >= fin) {
                throw new IllegalStateException("paquet plus court que prévu");
            }
            int b = ByteBufHelper.getUnsignedByte(tampon, i[0]++);
            valeur |= (b & 0x7F) << decalage;
            if ((b & 0x80) == 0) {
                return valeur;
            }
        }
        throw new IllegalStateException("nombre trop long");
    }

    private static void sauter(Object tampon, int[] i, int fin) {
        lire(tampon, i, fin);
    }
}
