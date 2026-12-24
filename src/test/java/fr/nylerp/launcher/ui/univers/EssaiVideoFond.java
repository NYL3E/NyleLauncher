package fr.nylerp.launcher.ui.univers;

import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.StackPane;
import javafx.scene.media.MediaView;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Essai à la main, sans fenêtre : ouvre la vidéo de fond NyleRP comme autant de démarrages du launcher, et dit si elle bouge.
 * À lancer sur Windows, ordinateur chargé (plusieurs à la fois) : c'est là que le décodeur du système lâche.
 *
 * <pre>java -cp … fr.nylerp.launcher.ui.univers.EssaiVideoFond [démarrages] [secondes] [/media/autre.mp4]</pre>
 */
public final class EssaiVideoFond {

    public static void main(String[] a) throws Exception {
        int n = a.length > 0 ? Integer.parseInt(a[0]) : 10, secondes = a.length > 1 ? Integer.parseInt(a[1]) : 12, echecs = 0, refaits = 0;
        String ressource = a.length > 2 ? a[2] : "/media/videolauncher1.mp4";
        Platform.startup(() -> { });
        for (int i = 1; i <= n; i++) {
            VideoFond video = new VideoFond(ressource);
            MediaView vue = new MediaView();
            int[] lecteurs = {0}, tours = {0};
            long debut = System.nanoTime();
            long premiere = -1;
            fx(() -> {
                vue.setFitWidth(320);
                vue.setPreserveRatio(true);
                vue.mediaPlayerProperty().addListener((o, avant, p) -> { if (p != null) lecteurs[0]++; });
                new Scene(new StackPane(vue), 320, 180);
                video.montrer(vue, () -> tours[0]++);
                video.lancer();
                return null;
            });
            Set<Integer> vues = new HashSet<>();
            int derniere = 0, fin = 0;
            while (System.nanoTime() - debut < secondes * 1_000_000_000L) {
                Thread.sleep(200);
                int image = fx(() -> empreinte(vue.snapshot(new SnapshotParameters(), null)));
                if (image == 0) continue;
                if (vues.add(image) && vues.size() == 2) premiere = (System.nanoTime() - debut) / 1_000_000;
                if (image != derniere && System.nanoTime() - debut > (secondes - 3) * 1_000_000_000L) fin++;
                derniere = image;
            }
            boolean bon = fin >= 3;                                        // elle bouge encore dans les trois dernières secondes
            if (!bon) echecs++;
            refaits += lecteurs[0] - 1;
            System.out.printf("%s %d : bouge après %d ms, %d images différentes, %d tour(s), %d lecteur(s)%n",
                    bon ? "OK  " : "FAIL", i, premiere, vues.size(), tours[0], lecteurs[0]);
            fx(() -> { video.ranger(); return null; });
        }
        System.out.printf("%d démarrages, %d sans vidéo, %d lecteurs refaits%n", n, echecs, refaits);
        System.exit(echecs == 0 ? 0 : 1);
    }

    /** 0 pour une image vide ou noire. */
    private static int empreinte(WritableImage im) {
        int h = 0;
        long lumiere = 0;
        for (int y = 3; y < im.getHeight(); y += 11) {
            for (int x = 3; x < im.getWidth(); x += 11) {
                int c = im.getPixelReader().getArgb(x, y);
                h = h * 31 + (c & 0xF8F8F8);
                if ((c >>> 24) > 0) lumiere += (c >> 16 & 255) + (c >> 8 & 255) + (c & 255);
            }
        }
        return lumiere < 200 ? 0 : h == 0 ? 1 : h;
    }

    private static <T> T fx(Callable<T> c) throws Exception {
        CompletableFuture<T> f = new CompletableFuture<>();
        Platform.runLater(() -> { try { f.complete(c.call()); } catch (Throwable t) { f.completeExceptionally(t); } });
        return f.get(60, TimeUnit.SECONDS);
    }
}
