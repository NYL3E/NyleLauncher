package fr.nylerp.launcher.skin;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Un skin se lit comme dans Minecraft 1.21.1 : anciens formats, corps opaque, bras fins, skins d'origine. */
class SkinTest {

    /** Chaque point porte sa propre couleur, pour suivre où il va. */
    private static BufferedImage damier(int hauteur) {
        BufferedImage i = new BufferedImage(64, hauteur, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < hauteur; y++) for (int x = 0; x < 64; x++) i.setRGB(x, y, couleur(x, y));
        return i;
    }

    private static int couleur(int x, int y) { return 0xFF000000 | x * 4 << 16 | y * 4 << 8 | 7; }

    private static byte[] png(BufferedImage i) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(i, "png", o);
        return o.toByteArray();
    }

    @Test void unAncienSkinRecopieSesMembresEnMiroir() throws IOException {
        int[] p = Skin.lire(png(damier(32)), false).points();
        for (int y = 0; y < 12; y++)
            for (int x = 0; x < 4; x++) {
                assertEquals(couleur(4 + 3 - x, 20 + y), p[(52 + y) * 64 + 20 + x], "devant de la jambe gauche");
                assertEquals(couleur(3 - x, 20 + y), p[(52 + y) * 64 + 24 + x], "la face du dehors passe de l'autre côté");
                assertEquals(couleur(44 + 3 - x, 20 + y), p[(52 + y) * 64 + 36 + x], "devant du bras gauche");
                assertEquals(couleur(40 + 3 - x, 20 + y), p[(52 + y) * 64 + 40 + x], "dehors du bras gauche");
            }
        assertEquals(0, p[34 * 64 + 20] >>> 24, "pas de seconde couche sur les membres d'un ancien skin");
    }

    @Test void leChapeauPleinDunAncienSkinDisparait() throws IOException {
        assertEquals(0, Skin.lire(png(damier(32)), false).points()[10 * 64 + 42] >>> 24, "tout plein : ce n'est pas un chapeau");
        BufferedImage troue = damier(32);
        troue.setRGB(63, 31, 0);
        assertEquals(couleur(42, 10), Skin.lire(png(troue), false).points()[10 * 64 + 42], "un seul point vide suffit à le garder");
    }

    @Test void leCorpsEstToujoursOpaqueLaSecondeCoucheGardeSaTransparence() throws IOException {
        BufferedImage i = damier(64);
        for (int[] p : new int[][]{{9, 9}, {21, 21}, {45, 21}, {37, 53}, {42, 10}, {21, 37}}) i.setRGB(p[0], p[1], 0x40102030);
        int[] p = Skin.lire(png(i), false).points();
        assertEquals(0xFF102030, p[9 * 64 + 9], "tête");
        assertEquals(0xFF102030, p[21 * 64 + 21], "torse");
        assertEquals(0xFF102030, p[21 * 64 + 45], "bras droit");
        assertEquals(0xFF102030, p[53 * 64 + 37], "bras gauche");
        assertEquals(0x40102030, p[10 * 64 + 42], "chapeau");
        assertEquals(0x40102030, p[37 * 64 + 21], "veste");
    }

    @Test void laTeteMontreLeVisagePuisSonChapeau() throws IOException {
        BufferedImage i = damier(64);
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) i.setRGB(40 + x, 8 + y, 0);
        int[] tete = Skin.lire(png(i), false).tete();
        for (int n = 0; n < 64; n++) assertEquals(couleur(8 + n % 8, 8 + n / 8), tete[n], "sans chapeau : le visage, ligne par ligne");

        i.setRGB(8, 8, 0xFF640A00);
        i.setRGB(40, 8, 0xFF0A1428);                                       // un point plein, un translucide (128 sur 255), un vide
        i.setRGB(9, 8, 0xFF640A00);
        i.setRGB(41, 8, 0x800A1428);
        tete = Skin.lire(png(i), false).tete();
        assertEquals(0xFF0A1428, tete[0]);
        assertEquals(0xFF370F14, tete[1], "(10 × 128 + 100 × 127) / 255 = 55, puis 15 et 20");
        assertEquals(couleur(10, 8), tete[2]);
        assertEquals(couleur(8, 8), Skin.lire(png(damier(32)), false).tete()[0], "le chapeau plein d'un ancien skin n'en est pas un");
    }

    @Test void unSkinDessinePourDesBrasFinsLesGardeMemeDeclareClassique() throws IOException {
        BufferedImage i = damier(64);
        assertFalse(Skin.lire(png(i), false).brasFins());
        assertTrue(Skin.lire(png(i), true).brasFins(), "ce que déclare le compte compte");
        for (int y = 0; y < 12; y++) for (int x = 0; x < 2; x++) { i.setRGB(54 + x, 20 + y, 0); i.setRGB(46 + x, 52 + y, 0); }
        assertTrue(Skin.lire(png(i), false).brasFins());
    }

    @Test void ceQuiNestPasUnSkinEstRefuse() {
        assertThrows(IOException.class, () -> Skin.lire("<html>bonjour</html>".getBytes(), false));
        assertThrows(IOException.class, () -> Skin.lire(png(new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB)), false));
        assertThrows(IOException.class, () -> Skin.lire(png(new BufferedImage(64, 48, BufferedImage.TYPE_INT_ARGB)), false));
    }

    @Test void leSkinDorigineEstCeluiQueLeJeuDonneACeJoueur() throws IOException {
        String[] noms = {"alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri"};
        for (int n = 0; n < 18; n++) {                                     // hashCode d'un UUID (0, n) : n
            boolean fins = n < 9;
            Skin s = Skin.origine(new UUID(0, n));
            assertEquals(fins, s.brasFins());
            try (var in = SkinTest.class.getResourceAsStream("/skins/" + (fins ? "fin/" : "classique/") + noms[n % 9] + ".png")) {
                assertEquals(Skin.lire(in.readAllBytes(), fins), s, noms[n % 9]);
            }
        }
        assertEquals(Skin.origine(new UUID(0, 17)), Skin.origine(new UUID(0, 0xFFFFFFFFL)), "un reste négatif revient à la fin de la liste, comme dans le jeu");
        assertNotEquals(Skin.origine(new UUID(0, 6)), Skin.origine(new UUID(0, 15)), "les deux Steve n'ont pas les mêmes bras");
    }
}
