package fr.nylerp.launcher.util;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Une erreur que rien ne rattrape : son contenu doit se lire dans launcher.log, sans jeton ni identifiant. */
class CrashReporterTest {

    @TempDir Path ici;
    private String maison;
    private Thread.UncaughtExceptionHandler avant;
    private final ListAppender<ILoggingEvent> journal = new ListAppender<>();

    @BeforeEach
    void isoler() {
        maison = System.setProperty("user.home", ici.toString());
        avant = Thread.getDefaultUncaughtExceptionHandler();
        journal.start();
        ((Logger) LoggerFactory.getLogger(CrashReporter.class)).addAppender(journal);
        CrashReporter.install();
    }

    @AfterEach
    void rendre() {
        ((Logger) LoggerFactory.getLogger(CrashReporter.class)).detachAppender(journal);
        Thread.setDefaultUncaughtExceptionHandler(avant);
        System.setProperty("user.home", maison);
    }

    private static void tomber(Throwable e) throws InterruptedException {
        Thread t = new Thread(() -> { sneaky(e); }, "essai-chute");
        t.start();
        t.join(5000);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneaky(Throwable e) throws T { throw (T) e; }

    private List<String> lignes() { return journal.list.stream().map(ILoggingEvent::getFormattedMessage).toList(); }

    @Test
    void leContenuEstDansLeJournalUneSeuleFoisEtSansSecret() throws Exception {
        Throwable e = new UnsatisfiedLinkError("no jfxwebkit in java.library.path: C:\\Windows;C:\\Programme-du-joueur\\bin\n"
                + "C:\\Windows;C:\\Users\\Prénom Nom\\AppData\\Local;/Users/prenom/Library/Java:/home/prenom access_token=SECRET 0f3a6c2e-1111-4222-8333-944455556666");
        tomber(e);
        assertEquals(1, lignes().size());
        String premiere = lignes().get(0);
        assertTrue(premiere.contains("UnsatisfiedLinkError: no jfxwebkit in java.library.path\n"), premiere);
        assertTrue(premiere.contains("thread=essai-chute") && premiere.contains("at " + CrashReporterTest.class.getName()), premiere);
        assertFalse(premiere.contains("SECRET") || premiere.contains("944455556666") || premiere.contains("Programme-du-joueur")
                || premiere.matches("(?is).*pr[eé]nom.*"), premiere);
        assertTrue(premiere.contains("C:\\Windows;C:\\Users\\<nom>\\AppData\\Local;/Users/<nom>/Library/Java:/home/<nom>"), premiere);
        tomber(e);
        assertTrue(lignes().get(1).endsWith("(même erreur que plus haut)"), lignes().get(1));
    }

    @Test
    void celuiQuiAttendEstPrevenu() throws Exception {
        Object[] vu = new Object[2];
        CrashReporter.prevenir((fil, e) -> { vu[0] = fil.getName(); vu[1] = e; });
        try {
            Throwable e = new IllegalStateException("essai");
            tomber(e);
            assertEquals("essai-chute", vu[0]);
            assertEquals(e, vu[1]);
        } finally {
            CrashReporter.prevenir(null);
        }
    }
}
