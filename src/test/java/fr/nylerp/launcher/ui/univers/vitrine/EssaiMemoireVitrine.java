package fr.nylerp.launcher.ui.univers.vitrine;

import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;

/**
 * Essai à la main, sans fenêtre : la vitrine se rafraîchit comme en plusieurs heures de launcher ouvert (une fois toutes les dix minutes), et l'on relève la mémoire gardée.
 * Jusqu'à la 1.1.22, chaque passage gardait les planches du précédent : la mémoire se remplissait en quelques heures et le launcher se figeait.
 *
 * <pre>java -Xmx1024m -cp … fr.nylerp.launcher.ui.univers.vitrine.EssaiMemoireVitrine [rafraîchissements]</pre>
 * Code de sortie 1 si la mémoire monte.
 */
public final class EssaiMemoireVitrine {
    public static void main(String[] a) throws Exception {
        int n = a.length > 0 ? Integer.parseInt(a[0]) : 60;
        Platform.startup(() -> { });
        VitrineMecenes[] v = new VitrineMecenes[1];
        fx(() -> v[0] = new VitrineMecenes(1, 1.12));
        Method lire = VitrineMecenes.class.getDeclaredMethod("lire");
        lire.setAccessible(true);
        var fil = DonneesMecenes.class.getDeclaredField("FIL");
        fil.setAccessible(true);
        ExecutorService service = (ExecutorService) fil.get(null);
        double debut = 0, fin = 0;
        for (int i = 1; i <= n; i++) {
            fx(() -> { try { lire.invoke(v[0]); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); } });
            service.submit(() -> { }).get(60, TimeUnit.SECONDS);
            double t = i * 600.0;
            fx(() -> { });
            fx(() -> { for (int k = 0; k < 20; k++) v[0].dessinerA(t + k * 30); });   // les passages se succèdent, comme à l'écran
            if (i == 5 || i % 10 == 0) {
                System.gc();
                fin = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1048576.0;
                if (i == 5) debut = fin;
                System.out.printf("%d rafraîchissements (%.1f h) : %.0f Mo gardés%n", i, i / 6.0, fin);
            }
        }
        boolean monte = fin > debut + 40;
        System.out.println(monte ? "LA MÉMOIRE MONTE" : "MÉMOIRE STABLE");
        System.exit(monte ? 1 : 0);
    }

    private static void fx(Runnable r) throws InterruptedException {
        CountDownLatch l = new CountDownLatch(1);
        Platform.runLater(() -> { try { r.run(); } finally { l.countDown(); } });
        if (!l.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("fil JavaFX bloqué");
    }
}
