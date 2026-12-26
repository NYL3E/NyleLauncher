package fr.nylerp.launcher.auth;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le repère de la page intégrée, et ce qui permet de dire qu'elle est tombée. */
class PageIntegreeTest {

    private static final String OUVERTURE = "18:33:52.960 [ForkJoinPool] DEBUG MicrosoftAuth - Calling loginWithAsyncWebview()…\n";

    @TempDir Path ici;
    private String maison;

    @BeforeEach
    void isoler() { maison = System.setProperty("user.home", ici.toString()); }

    @AfterEach
    void rendre() { System.setProperty("user.home", maison); }

    @Test
    void leRepereRestePoseTantQueRienNeLeRetire() {
        assertFalse(PageIntegree.enPanne());
        PageIntegree.poser();
        assertTrue(PageIntegree.enPanne());                       // le launcher est mort : au lancement suivant, il est encore là
        PageIntegree.retirer();
        assertFalse(PageIntegree.enPanne());
    }

    @Test
    void ceQueDitLeJournalDUneVersionSansRepere() {
        assertTrue(PageIntegree.sansSuite("démarrage\n" + OUVERTURE));
        assertTrue(PageIntegree.sansSuite(OUVERTURE + "Microsoft login FAILED: annulée\n" + OUVERTURE + "[JavaFX Application Thread] ERROR [CrashReporter] wrote crash.log\ndémarrage\n"));
        assertFalse(PageIntegree.sansSuite(OUVERTURE + "Microsoft login OK — Essai (0)\n"));
        assertFalse(PageIntegree.sansSuite(OUVERTURE + "Microsoft login FAILED: annulée (fenêtre fermée)\n"));
        assertFalse(PageIntegree.sansSuite("démarrage\n"));
    }

    @Test
    void ceJournalPoseLeRepereUneFoisPourToutes() throws Exception {
        Path journal = Path.of(new fr.nylerp.launcher.util.LogDirPropertyDefiner().getPropertyValue(), "launcher.log");
        org.junit.jupiter.api.Assumptions.assumeTrue(journal.startsWith(ici));
        Files.writeString(journal, OUVERTURE);
        assertTrue(PageIntegree.enPanne());
        Files.delete(journal);
        assertTrue(PageIntegree.enPanne());
    }

    @Test
    void uneErreurEstCelleDeLaPageSeulementQuandElleEnVient() {
        Thread fx = new Thread("JavaFX Application Thread"), autre = new Thread("nyle-annonces");
        Throwable etrangere = pile("fr.nylerp.launcher.ui.Decor"), web = pile("com.sun.webkit.WebPage");
        assertTrue(PageIntegree.vientDeLaPage(fx, etrangere, false));                         // rien à l'écran encore : c'est l'ouverture
        assertTrue(PageIntegree.vientDeLaPage(new Thread("AWT-EventQueue-0"), etrangere, false));
        assertFalse(PageIntegree.vientDeLaPage(autre, etrangere, false));
        assertFalse(PageIntegree.vientDeLaPage(fx, etrangere, true));                         // page affichée : une panne d'ailleurs ne la ferme pas
        assertTrue(PageIntegree.vientDeLaPage(fx, web, true));
        assertTrue(PageIntegree.vientDeLaPage(autre, new RuntimeException("emballée", web), true));
    }

    private static Throwable pile(String classe) {
        Throwable t = new UnsatisfiedLinkError("essai");
        t.setStackTrace(new StackTraceElement[]{new StackTraceElement(classe, "faire", "X.java", 1)});
        return t;
    }
}
