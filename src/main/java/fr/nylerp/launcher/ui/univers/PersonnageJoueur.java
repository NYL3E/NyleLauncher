package fr.nylerp.launcher.ui.univers;

import fr.nylerp.launcher.skin.PeintreJoueur;
import fr.nylerp.launcher.skin.Skin;
import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.SoftReference;

/**
 * Le petit guerrier de droite des mini-jeux, dans la peau du joueur : même pose, même épée, même lumière que la scène.
 * À appeler hors du fil d'affichage.
 */
public final class PersonnageJoueur {

    /** Sa place dans la scène de 2360 × 1400, en pixels de la scène. */
    public static final int X = 1366, Y = 907, LARGEUR = 328, HAUTEUR = 318;

    @SuppressWarnings("unchecked")
    private static final SoftReference<PeintreJoueur>[] PEINTRES = new SoftReference[2];

    private PersonnageJoueur() { }

    /** @param finesse pixels de l'image par pixel de la scène */
    public static Image peindre(Skin skin, double finesse) throws IOException {
        PeintreJoueur peintre = peintre(skin.brasFins());
        long debut = System.nanoTime();
        PeintreJoueur.Peinture p = peintre.peindre(skin.points(), finesse);
        LoggerFactory.getLogger(PersonnageJoueur.class).info("Personnage du joueur peint en {} ms ({} × {})", (System.nanoTime() - debut) / 1_000_000, p.largeur(), p.hauteur());
        WritableImage image = new WritableImage(p.largeur(), p.hauteur());
        image.getPixelWriter().setPixels(0, 0, p.largeur(), p.hauteur(), PixelFormat.getIntArgbPreInstance(), p.pixels(), 0, p.largeur());
        return image;
    }

    public static PeintreJoueur peintre(boolean brasFins) throws IOException {
        int n = brasFins ? 1 : 0;
        synchronized (PEINTRES) {
            PeintreJoueur p = PEINTRES[n] == null ? null : PEINTRES[n].get();
            if (p != null) return p;
            String nom = "/images/univers/minijeux/joueur-" + (brasFins ? "fin" : "classique");
            try (InputStream donnees = PersonnageJoueur.class.getResourceAsStream(nom + ".bin"); InputStream lumiere = PersonnageJoueur.class.getResourceAsStream(nom + ".jpg")) {
                BufferedImage i = ImageIO.read(lumiere);
                p = new PeintreJoueur(donnees.readAllBytes(), i.getRGB(0, 0, i.getWidth(), i.getHeight(), null, 0, i.getWidth()));
            }
            PEINTRES[n] = new SoftReference<>(p);
            return p;
        }
    }
}
