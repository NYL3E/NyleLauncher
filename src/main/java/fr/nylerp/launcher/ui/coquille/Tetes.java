package fr.nylerp.launcher.ui.coquille;

import fr.nylerp.launcher.auth.Account;
import fr.nylerp.launcher.config.ModeDeJeu;
import fr.nylerp.launcher.skin.SkinJoueur;
import javafx.application.Platform;
import javafx.scene.image.Image;
import javafx.scene.image.WritableImage;

import java.util.function.Consumer;

/**
 * La tête d'un compte, tirée du même skin que le personnage des mini-jeux ({@link SkinJoueur}) : la dernière connue tout de suite,
 * puis la nouvelle si le skin a changé. Steve seulement quand on n'en sait rien (réseau coupé).
 */
final class Tetes {

    private Tetes() { }

    /**
     * @param relire   refaire une recherche ancienne ({@link SkinJoueur#suivre}) ; seulement quand le personnage la refait aussi
     * @param surImage appelé sur le fil JavaFX, dès que la tête est connue puis chaque fois qu'elle change
     */
    static void charger(Account compte, boolean relire, Consumer<Image> surImage) {
        if (compte == null || compte.uuid() == null) { surImage.accept(steve()); return; }
        SkinJoueur.officiel().suivre(compte, ModeDeJeu.courant(), relire, skin -> {
            Image tete = skin == null ? steve() : image(skin.tete());
            Platform.runLater(() -> surImage.accept(tete));
        });
    }

    private static Image steve() { return new Image(Tetes.class.getResourceAsStream("/images/steve_head.png"), 64, 64, true, false); }

    /** Huit pixels par point : JavaFX adoucit toujours un agrandissement, une image de 8 × 8 serait floue. */
    private static Image image(int[] points) {
        WritableImage image = new WritableImage(64, 64);
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) image.getPixelWriter().setArgb(x, y, points[y / 8 * 8 + x / 8]);
        return image;
    }
}
