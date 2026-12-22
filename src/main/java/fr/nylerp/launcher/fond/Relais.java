package fr.nylerp.launcher.fond;

import com.google.gson.JsonParser;
import fr.nylerp.launcher.config.Constants;
import fr.nylerp.launcher.jeu.JeuOuvert;
import fr.nylerp.launcher.update.ModpackUpdater;
import fr.nylerp.launcher.util.Downloader;
import fr.nylerp.launcher.util.HeapRelaunch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Le passage de relais entre deux versions du launcher.
 *
 * <p>Le socle ne lit le manifeste qu'à son démarrage. Un launcher resté dans la barre système gardait donc sa version
 * jusqu'au redémarrage du PC, et un double-clic sur son icône n'y changeait rien : le nouveau processus trouvait
 * l'ancien, lui passait la main et s'arrêtait (22/12/2026). Depuis la 1.1.16 :
 * <ul>
 *   <li>un second lancement PLUS RÉCENT que le launcher en place prend sa place ({@link InstanceUnique}) ;</li>
 *   <li>un launcher en fond relit le manifeste ({@link #PERIODE_S}) et, si une version plus récente est sortie,
 *       démarre un second launcher : c'est le socle qui la télécharge et la vérifie, puis elle prend le relais. Si le
 *       téléchargement échoue, le second repart sur la même version, constate qu'il n'apporte rien et s'arrête.</li>
 * </ul>
 * Jamais pendant une partie ni une synchronisation du pack ; jamais sous les yeux du joueur sans son clic.
 */
final class Relais {

    private static final Logger LOG = LoggerFactory.getLogger(Relais.class);

    /** Un quart d'heure ; la propriété sert aux essais. */
    static final int PERIODE_S = Integer.getInteger("nyle.relais.periode", 15 * 60);
    /** Une version qui n'arrive pas à s'installer (antivirus, réseau) n'est pas retéléchargée toute la journée. */
    static final int ESSAIS_MAX = 3;
    /** Le temps qu'une version démarrée prenne la place : pendant ce délai, on n'en démarre pas une seconde. */
    private static final long DEPART_NS = TimeUnit.MINUTES.toNanos(3);

    private static ScheduledExecutorService minuterie;
    private static String versionEssayee = "", versionAnnoncee = "";
    private static int essais;
    private static long dernierDepart = -DEPART_NS;

    private Relais() { }

    // ── Versions ─────────────────────────────────────────────────────────────────────────────────

    /** {@code a} est-elle une version strictement plus récente que {@code b} ? Faux dès que l'une est illisible. */
    static boolean plusRecente(String a, String b) {
        if (a == null || b == null || !a.matches("\\d+(\\.\\d+){0,3}") || !b.matches("\\d+(\\.\\d+){0,3}")) return false;
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int d = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0, i < y.length ? Integer.parseInt(y[i]) : 0);
            if (d != 0) return d > 0;
        }
        return false;
    }

    // ── Prendre la place d'une version qui ne connaît pas le relais (1.1.15 et avant) ────────────

    /**
     * Ferme les autres processus du même exécutable installé. Sans effet, et {@code false}, si un jeu tourne ou si ce
     * processus est un {@code java} nu (développement).
     */
    static boolean fermerAnciennes() {
        ProcessHandle moi = ProcessHandle.current();
        String exe = moi.info().command().orElse(null);
        if (exe == null || estJava(exe) || JeuOuvert.enCours()) return false;
        Set<Long> famille = new HashSet<>();                       // sous Windows, l'exécutable installé est aussi notre parent
        for (ProcessHandle p = moi; p != null; p = p.parent().orElse(null)) if (!famille.add(p.pid())) break;
        List<ProcessHandle> anciennes = ProcessHandle.allProcesses()
                .filter(p -> !famille.contains(p.pid()) && exe.equals(p.info().command().orElse(null))).toList();
        if (anciennes.isEmpty()) return false;
        LOG.info("Relais : fermeture de la version précédente ({})", anciennes.stream().map(ProcessHandle::pid).toList());
        anciennes.forEach(ProcessHandle::destroy);
        CompletableFuture<?> fin = CompletableFuture.allOf(anciennes.stream().map(ProcessHandle::onExit).toArray(CompletableFuture[]::new));
        try {
            fin.get(5, TimeUnit.SECONDS);
        } catch (Exception tropLong) {
            anciennes.forEach(ProcessHandle::destroyForcibly);
        }
        return true;
    }

    private static boolean estJava(String exe) {
        String nom = Path.of(exe).getFileName().toString().toLowerCase(Locale.ROOT);
        return nom.equals("java") || nom.equals("java.exe") || nom.equals("javaw") || nom.equals("javaw.exe");
    }

    // ── Se renouveler en restant en fond ─────────────────────────────────────────────────────────

    static synchronized void surveiller() {
        if (minuterie != null || DemarrageAuto.executableInstalle() == null) return;
        minuterie = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "nyle-relais");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        minuterie.scheduleWithFixedDelay(Relais::passer, Math.min(180, PERIODE_S), PERIODE_S, TimeUnit.SECONDS);
    }

    /** La fenêtre vient d'être rangée : c'est le bon moment pour regarder. */
    static synchronized void bientot() {
        if (minuterie != null) minuterie.schedule(Relais::passer, 8, TimeUnit.SECONDS);
    }

    static synchronized void arreter() {
        if (minuterie != null) minuterie.shutdownNow();
    }

    /** Rien en cours que l'on couperait en s'arrêtant. */
    static boolean libre() {
        return !ModpackUpdater.syncEnCours() && !JeuOuvert.enCours();
    }

    private static void passer() {
        try {
            String v = JsonParser.parseString(Downloader.toString(manifeste() + "?t=" + System.currentTimeMillis()))
                    .getAsJsonObject().get("version").getAsString();
            if (!plusRecente(v, Constants.runningPayloadVersion()) || !libre()) return;
            if (Fond.fenetreVisible()) {
                if (v.equals(versionAnnoncee)) return;
                versionAnnoncee = v;
                Fond.notifier("Nouvelle version du launcher", "Clique ici pour la charger, tes réglages sont gardés.", () -> lancer(false));
                return;
            }
            if (System.nanoTime() - dernierDepart < DEPART_NS) return;
            if (!v.equals(versionEssayee)) { versionEssayee = v; essais = 0; }
            if (++essais > ESSAIS_MAX) return;
            LOG.info("Relais : la {} est sortie, ce launcher ({}) lui laisse la place", v, Constants.runningPayloadVersion());
            dernierDepart = System.nanoTime();
            lancer(true);
        } catch (Throwable t) {
            LOG.info("Relais : vérification remise à plus tard ({})", t.toString());
        }
    }

    /** Celui que lit le socle ({@code Bootstrap.manifestUrlFor}) ; la propriété sert aux essais. */
    private static String manifeste() {
        return System.getProperty("nylerp.devManifestUrl", Constants.DEV
                ? "https://github.com/NYL3E/NyleLauncher/releases/download/dev-payload/manifest.json"
                : "https://nyle-mc-server.pages.dev/launcher/manifest.json");
    }

    /** Démarre un second launcher ; il prendra la place de celui-ci s'il est bien plus récent. */
    private static void lancer(boolean enFond) {
        Path exe = DemarrageAuto.executableInstalle();
        if (exe == null) return;
        try {
            ProcessBuilder pb = new ProcessBuilder(commande(exe, enFond))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
            HeapRelaunch.scrubInjectedEnv(pb.environment());
            pb.environment().remove("_JPACKAGE_LAUNCHER");       // sinon l'exécutable se croit déjà relancé par lui-même
            pb.start();
        } catch (Exception e) {
            LOG.warn("Relais : impossible de démarrer la nouvelle version : {}", e.toString());
        }
    }

    static List<String> commande(Path exe, boolean enFond) {
        if (Systeme.mac()) {                                      // « -n » : une seconde instance, sinon macOS réveille celle-ci
            String app = DemarrageAutoMac.bundle(exe).toString();
            return enFond ? List.of("/usr/bin/open", "-n", "-g", "-a", app, "--args", Fond.ARG_FOND)
                          : List.of("/usr/bin/open", "-n", "-a", app);
        }
        return enFond ? List.of(exe.toString(), Fond.ARG_FOND) : List.of(exe.toString());
    }
}
