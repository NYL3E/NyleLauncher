package fr.nylerp.launcher.ui.univers;

import fr.nylerp.launcher.update.Medias;
import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.util.Duration;

/**
 * Une vidéo de fond qui tourne en boucle. Son lecteur vit aussi longtemps que le launcher et passe d'une vue à l'autre
 * (changement de compte). Sur le fil d'affichage seulement.
 *
 * <p>JavaFX 21 demande deux précautions (mesures du 23/12/2026) :
 * <ul>
 * <li><b>Mac</b> : lancer un lecteur vidéo avant sa première image, ou le détruire, peut figer tout le launcher : JavaFX
 *     arrête le minuteur d'écran ({@code CVDisplayLinkStop}) au moment où le système le relance, et cet arrêt ne rend jamais la
 *     main. Un lecteur se crée donc à l'arrêt, ne se lance qu'une fois sa première image passée, et ne se détruit pas.</li>
 * <li><b>Windows</b> : JavaFX arrête et relance le décodeur du système au départ et à chaque tour. Sur un ordinateur chargé, ce
 *     décodeur manque parfois la première image, et ne rend plus rien jusqu'à l'image clé suivante. Sans image clé suivante :
 *     {@code ERROR_MEDIA_INVALID}, ou une boucle folle. La vidéo en porte donc une toutes les demi-secondes, et un lecteur neuf
 *     remplace celui qui a lâché.</li>
 * </ul>
 */
final class VideoFond {

    private static final boolean MAC = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("mac");
    /** Mac : images de l'interface à laisser passer avant de lancer (des images et non des secondes, pour un ordinateur chargé aussi). */
    private static final int ATTENTE = MAC ? 45 : 0;
    private static final int PANNES_MAX = 5;

    private final String ressource;
    private MediaPlayer lecteur;
    private MediaView vue;
    private Runnable surTour;
    private boolean prete, voulue, muet = true;
    private double volume = 1;
    private long dernierTour;
    private int pannes;

    /** @param ressource la vidéo dans le jar, « /media/….mp4 » */
    VideoFond(String ressource) { this.ressource = ressource; }

    /** Montre la vidéo dans cette vue. {@code surTour} est appelé à la fin de chaque tour. */
    void montrer(MediaView vue, Runnable surTour) {
        this.vue = vue;
        this.surTour = surTour;
        pannes = 0;
        if (lecteur == null) creer();
        else vue.setMediaPlayer(lecteur);
    }

    /** Range la vidéo : à l'arrêt, sans vue, prête à resservir. */
    void ranger() {
        arreter();
        if (vue != null) vue.setMediaPlayer(null);
        vue = null;
    }

    /** Vrai quand une image peut s'afficher tout de suite. */
    boolean prete() { return prete; }

    void lancer() { voulue = true; if (prete) lecteur.play(); }
    void arreter() { voulue = false; if (prete) lecteur.pause(); }
    void rembobiner() { if (prete) lecteur.seek(Duration.ZERO); }
    void muet(boolean m) { muet = m; if (lecteur != null) lecteur.setMute(m); }
    void volume(double v) { volume = v; if (lecteur != null) lecteur.setVolume(v); }

    private void creer() {
        try {
            MediaPlayer p = new MediaPlayer(new Media(Medias.urlOuClasspath(
                    "nylerp/" + ressource.substring(ressource.lastIndexOf('/') + 1), ressource)));
            lecteur = p;
            p.setMute(muet);
            p.setVolume(volume);
            p.setCycleCount(MediaPlayer.INDEFINITE);
            p.setOnReady(() -> new AnimationTimer() {
                private int images;
                @Override public void handle(long t) {
                    if (images++ < ATTENTE) return;
                    stop();
                    if (p != lecteur) return;
                    prete = true;
                    dernierTour = System.nanoTime();
                    if (voulue) p.play();
                }
            }.start());
            p.setOnError(() -> refaire(p, String.valueOf(p.getError())));
            p.setOnRepeat(() -> {
                long ecart = System.nanoTime() - dernierTour;
                dernierTour += ecart;
                if (ecart / 1e6 < p.getTotalDuration().toMillis() / 2) { refaire(p, "un tour en " + ecart / 1_000_000 + " ms"); return; }
                pannes = 0;
                if (p == lecteur) surTour.run();
            });
            vue.setMediaPlayer(p);
        } catch (Throwable e) {   // une bibliothèque de lecture absente du système aussi : le fond reste uni
            System.err.println("[VideoFond] " + ressource + " illisible : " + e);
        }
    }

    /** Ce lecteur a lâché : un neuf repart, un peu plus tard à chaque fois. Un tour complet remet le compte à zéro. */
    private void refaire(MediaPlayer p, String raison) {
        if (p != lecteur) return;
        System.err.println("[VideoFond] " + ressource + ", lecteur refait : " + raison);
        lecteur = null;
        prete = false;
        if (MAC) p.pause(); else p.dispose();
        if (vue == null) return;
        vue.setMediaPlayer(null);
        surTour.run();
        if (++pannes > PANNES_MAX) return;
        PauseTransition attente = new PauseTransition(Duration.millis(300 * pannes));
        attente.setOnFinished(e -> { if (lecteur == null && vue != null) creer(); });
        attente.play();
    }
}
