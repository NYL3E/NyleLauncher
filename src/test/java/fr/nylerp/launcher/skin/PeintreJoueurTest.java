package fr.nylerp.launcher.skin;

import fr.nylerp.launcher.ui.univers.PersonnageJoueur;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/** Le personnage peint par le launcher est celui de la scène 3D, quel que soit le skin. */
class PeintreJoueurTest {

    /** La place de la couche {@code adversaire} dans {@code scene.json}. */
    private static final int COUCHE_X = 1372, COUCHE_Y = 915;

    private static Skin guerrierBleu() throws IOException {
        try (InputStream in = PeintreJoueurTest.class.getResourceAsStream("/skins/guerrier-bleu.png")) { return Skin.lire(in.readAllBytes(), false); }
    }

    private static BufferedImage couche(String nom) throws IOException {
        try (InputStream in = PeintreJoueurTest.class.getResourceAsStream("/images/univers/minijeux/" + nom)) { return ImageIO.read(in); }
    }

    /** Le même skin, sa seconde couche refaite point par point. */
    private static int[] secondeCouche(Skin skin, IntUnaryOperator point) {
        int[] p = skin.points().clone();
        for (int y = 0; y < 64; y++)
            for (int x = 0; x < 64; x++)
                if (y < 16 ? x >= 32 : y >= 32 && y < 48 || y >= 48 && (x < 16 || x >= 48)) p[y * 64 + x] = point.applyAsInt(y * 64 + x);
        return p;
    }

    private static int pleins(PeintreJoueur.Peinture p) {
        int n = 0;
        for (int v : p.pixels()) if (v >>> 24 > 250) n++;
        return n;
    }

    @Test void leGuerrierBleuRessembleACeluiDeLaScene() throws IOException {
        PeintreJoueur.Peinture p = PersonnageJoueur.peintre(false).peindre(guerrierBleu().points(), 1);
        assertEquals(PersonnageJoueur.LARGEUR, p.largeur());
        assertEquals(PersonnageJoueur.HAUTEUR, p.hauteur());
        BufferedImage couleur = couche("adversaire.jpg"), masque = couche("adversaire-a.png");
        long ecart = 0, forme = 0;
        int n = 0;
        for (int y = 0; y < masque.getHeight(); y++)
            for (int x = 0; x < masque.getWidth(); x++) {
                int o = masque.getRaster().getSample(x, y, 0), q = p.pixels()[(y + COUCHE_Y - PersonnageJoueur.Y) * p.largeur() + x + COUCHE_X - PersonnageJoueur.X];
                if (o == 0 && q == 0) continue;
                n++;
                forme += Math.abs(o - (q >>> 24));
                for (int c = 0; c < 24; c += 8) ecart += Math.abs((couleur.getRGB(x, y) >> c & 255) * o / 255 - (q >> c & 255));
            }
        double moyen = ecart / 3.0 / n;
        assertTrue(moyen < 4, "écart moyen de couleur : " + moyen + " niveaux sur 255");
        assertTrue(forme / (double) n < 3, "écart moyen de silhouette : " + forme / (double) n);
    }

    /** Une seconde couche à trous laisse voir le corps, jamais le décor. */
    @Test void aucunTrouDansLePersonnage() throws IOException {
        for (Skin skin : new Skin[]{guerrierBleu(), Skin.origine(new UUID(0, 0))}) {
            PeintreJoueur peintre = PersonnageJoueur.peintre(skin.brasFins());
            PeintreJoueur.Peinture nu = peintre.peindre(secondeCouche(skin, i -> 0), 1);
            for (IntUnaryOperator couche : new IntUnaryOperator[]{i -> (i + i / 64) % 2 == 0 ? 0xFFFF00FF : 0, i -> 0x80FF00FF, i -> i % 3 == 0 ? 0x60FF00FF : 0xFFFF00FF}) {
                PeintreJoueur.Peinture p = peintre.peindre(secondeCouche(skin, couche), 1);
                for (int i = 0; i < p.pixels().length; i++)
                    assertTrue(p.pixels()[i] >>> 24 >= nu.pixels()[i] >>> 24, "trou au point " + i % p.largeur() + ", " + i / p.largeur());
                assertTrue(pleins(p) > pleins(nu), "la seconde couche a son relief");
            }
        }
    }

    @Test void unPixelPresqueInvisibleNeSeDessinePas() throws IOException {
        Skin skin = guerrierBleu();
        PeintreJoueur peintre = PersonnageJoueur.peintre(false);
        assertArrayEquals(peintre.peindre(secondeCouche(skin, i -> 0), 0.5).pixels(), peintre.peindre(secondeCouche(skin, i -> 0x19FFFFFF), 0.5).pixels());
    }

    @Test void lesBrasFinsSontPlusFins() throws IOException {
        int[] sansCouche = secondeCouche(guerrierBleu(), i -> 0);
        assertTrue(pleins(PersonnageJoueur.peintre(true).peindre(sansCouche, 1)) < pleins(PersonnageJoueur.peintre(false).peindre(sansCouche, 1)));
    }

    @Test void ilSePeintATouteTailleEtToujoursPareil() throws IOException {
        PeintreJoueur peintre = PersonnageJoueur.peintre(false);
        int[] skin = guerrierBleu().points();
        for (double finesse : new double[]{0.01, 0.23, 0.515, 0.64375, 1}) {
            PeintreJoueur.Peinture p = peintre.peindre(skin, finesse);
            assertEquals(Math.round(PersonnageJoueur.LARGEUR * finesse), p.largeur());
            assertEquals(Math.round(PersonnageJoueur.HAUTEUR * finesse), p.hauteur());
            for (int v : p.pixels()) {
                int o = v >>> 24;
                assertTrue((v >> 16 & 255) <= o && (v >> 8 & 255) <= o && (v & 255) <= o, "couleurs prémultipliées");
            }
            assertArrayEquals(p.pixels(), peintre.peindre(skin, finesse).pixels(), "le partage entre les cœurs ne change rien");
        }
    }
}
