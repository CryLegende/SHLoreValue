package org.Cry_Legende.sHLoreValue;

import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La ligne de valeur : son nombre, et sa reconnaissance sur un objet qui la porte en vrai. */
class LigneTest {

    @Test
    void nombreSansDecimaleInutile() {
        assertEquals("5", SHLoreValue.nombre(5));
        assertEquals("0.5", SHLoreValue.nombre(0.5));
        assertEquals("5000000000", SHLoreValue.nombre(5e9), "au-delà d'un entier de 32 bits");
    }

    @Test
    void ligneReconnueQuelleQueSoitSaValeur() {
        Pattern ligne = SHLoreValue.bakedLinePattern("&8%value% Niv. d'île");
        for (double valeur : new double[] {1, 0.25, 5e9, 1e16}) {
            assertTrue(ligne.matcher(SHLoreValue.nombre(valeur) + " Niv. d'île").matches(), String.valueOf(valeur));
        }
        assertFalse(ligne.matcher("Vaut 12 Niv. d'île").matches());
        assertFalse(ligne.matcher("Niv. d'île").matches());
        assertNull(SHLoreValue.bakedLinePattern("&8Sans valeur"));
    }

    @Test
    void blocsDesAutresPlugins() {
        assertTrue(SHLoreValue.blocAutrePlugin("BDC:LAMPE"));
        assertFalse(SHLoreValue.blocAutrePlugin("minecraft:stone"));
        assertFalse(SHLoreValue.blocAutrePlugin("STONE"));
    }
}
