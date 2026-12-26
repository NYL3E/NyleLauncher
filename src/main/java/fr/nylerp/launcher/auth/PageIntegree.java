package fr.nylerp.launcher.auth;

import fr.litarvan.openauth.microsoft.LoginFrame;
import fr.nylerp.launcher.auth.ConnexionImpossible.Motif;
import fr.nylerp.launcher.config.AppPaths;
import fr.nylerp.launcher.util.CrashReporter;
import fr.nylerp.launcher.util.LogDirPropertyDefiner;
import javafx.concurrent.Worker;
import javafx.embed.swing.JFXPanel;
import javafx.scene.web.WebView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.EventQueue;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.concurrent.CompletableFuture;

/**
 * La page de connexion de Microsoft dans le launcher (la fenêtre d'OpenAuth), avec un filet.
 *
 * <p>Sur certains PC elle tombe dès l'ouverture (26/12/2026) : tantôt une erreur sur le fil JavaFX, que rien ne rattrapait et
 * qui laissait « Connexion… » à l'écran, tantôt tout le launcher qui disparaît sans une ligne. Un repère est donc posé AVANT
 * d'ouvrir et retiré à toute fin normale, arrêt propre du launcher compris. Tant qu'il est là, la page a déjà échoué sur ce PC :
 * on ne la rouvre plus d'office, la connexion passe par le navigateur.
 */
public final class PageIntegree {

    private static final Logger LOG = LoggerFactory.getLogger(PageIntegree.class);

    /** La page a-t-elle déjà fait tomber le launcher sur ce PC ? */
    public static boolean enPanne() {
        if (Files.exists(repere())) return true;
        if (!sansSuite(ancienJournal())) return false;
        LOG.info("Page intégrée : d'après le journal, une version précédente du launcher n'en est pas revenue");
        poser();
        return true;
    }

    /**
     * Ouvre la page. Rend l'adresse sur laquelle Microsoft a fini ; {@link Motif#ANNULEE} si le joueur ferme la fenêtre,
     * {@link Motif#PAGE_EN_PANNE} si elle ne s'ouvre pas. Annuler l'attente referme la fenêtre.
     */
    static CompletableFuture<String> ouvrir(String url) {
        poser();
        Thread arretPropre = new Thread(PageIntegree::retirer, "nyle-page-microsoft");
        Runtime.getRuntime().addShutdownHook(arretPropre);
        CompletableFuture<String> issue = new CompletableFuture<>();
        Fenetre[] ouverte = new Fenetre[1];
        CrashReporter.prevenir((fil, e) -> {
            if (vientDeLaPage(fil, e, ouverte[0] != null && ouverte[0].affichee)) issue.completeExceptionally(enPanne(e));
        });
        issue.whenComplete((adresse, e) -> {
            CrashReporter.prevenir(null);
            try { Runtime.getRuntime().removeShutdownHook(arretPropre); } catch (IllegalStateException leLauncherSArrete) { return; }
            Fenetre f = ouverte[0];
            // Refermée par le joueur, ou laissée pour un autre chemin après s'être montrée : elle marche. Jamais montrée : non.
            boolean normale = e == null || ConnexionImpossible.de(e).motif == Motif.ANNULEE && (!issue.isCancelled() || f != null && f.affichee);
            if (normale) retirer();
            if (f != null) EventQueue.invokeLater(f::dispose);
        });
        CompletableFuture.runAsync(() -> {
            ouverte[0] = new Fenetre(issue);
            ouverte[0].start(url).whenComplete((adresse, e) -> {
                if (adresse != null) issue.complete(adresse);
                else issue.completeExceptionally(new ConnexionImpossible(Motif.ANNULEE, "fenêtre fermée"));
            });
        }).whenComplete((rien, e) -> { if (e != null) issue.completeExceptionally(enPanne(e)); });
        return issue;
    }

    private static ConnexionImpossible enPanne(Throwable e) {
        LOG.error("Page intégrée : elle ne s'ouvre pas sur ce PC, on passera par le navigateur\n{}", CrashReporter.pile(e));
        return new ConnexionImpossible(Motif.PAGE_EN_PANNE, CrashReporter.scrub(e.toString()), e);
    }

    /** La fenêtre d'OpenAuth, inchangée, sauf qu'une erreur à l'ouverture est dite au lieu de se perdre sur le fil JavaFX. */
    private static final class Fenetre extends LoginFrame {
        private final transient CompletableFuture<String> issue;
        volatile boolean affichee;

        Fenetre(CompletableFuture<String> issue) { this.issue = issue; }

        @Override
        protected void init(String url) {
            if (issue.isDone()) return;
            try {
                super.init(url);
                WebView page = (WebView) ((JFXPanel) getContentPane()).getScene().getRoot();
                page.getEngine().getLoadWorker().stateProperty().addListener((o, a, b) -> {
                    if (b == Worker.State.SUCCEEDED) affichee = true;
                });
            } catch (Throwable e) {
                issue.completeExceptionally(enPanne(e));
            }
        }
    }

    /** Tant que la page n'est pas à l'écran, toute erreur d'un fil d'affichage est la sienne ; ensuite, seulement si la pile y passe. */
    static boolean vientDeLaPage(Thread fil, Throwable e, boolean affichee) {
        if (!affichee && (fil.getName().startsWith("JavaFX") || fil.getName().startsWith("AWT-"))) return true;
        for (Throwable t = e; t != null; t = t.getCause())
            for (StackTraceElement s : t.getStackTrace()) {
                String c = s.getClassName();
                if (c.startsWith("com.sun.webkit.") || c.startsWith("com.sun.javafx.webkit.") || c.startsWith("javafx.scene.web.")
                        || c.startsWith("fr.litarvan.openauth.")) return true;
            }
        return false;
    }

    // ── Le repère ────────────────────────────────────────────────────────────────────────────────

    static Path repere() { return AppPaths.launcherState().resolve("page-microsoft-en-panne.txt"); }

    static void poser() {
        try {
            Files.writeString(repere(), "Page Microsoft du launcher ouverte le " + LocalDateTime.now() + ", pas encore refermée normalement.\n"
                    + "Tant que ce fichier est là, la connexion passe par le navigateur. Le supprimer pour réessayer la page.\n");
        } catch (Exception e) {
            LOG.warn("Page intégrée : repère non écrit ({})", e.toString());
        }
    }

    static void retirer() {
        try { Files.deleteIfExists(repere()); } catch (Exception e) { LOG.warn("Page intégrée : repère non retiré ({})", e.toString()); }
    }

    /**
     * Les versions d'avant la 1.1.20 n'avaient pas de repère, mais leur journal le dit : une ouverture sans aucune suite. Le
     * joueur dont le launcher tombait n'a pas à le voir tomber une fois de plus.
     */
    static boolean sansSuite(String journal) {
        int ouverture = journal.lastIndexOf("Calling loginWithAsyncWebview()");
        return ouverture >= 0 && journal.indexOf("Microsoft login ", ouverture) < 0;
    }

    private static String ancienJournal() {
        try {
            return Files.readString(Path.of(new LogDirPropertyDefiner().getPropertyValue(), "launcher.log"), StandardCharsets.ISO_8859_1);
        } catch (Exception absent) {
            return "";
        }
    }

    private PageIntegree() { }
}
