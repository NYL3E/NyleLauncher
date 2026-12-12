package fr.nylerp.launcher.launch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.*;

/** Fin du jeu (12/12/2026) : ce que le launcher dit, et d'après quel fichier. */
class FinDuJeuTest {

    private Path jeu;
    private Path sortie;
    private long debut;

    private static final String JOURNAL_NORMAL = String.join("\n",
            "[20:41:48] [main/INFO]: Loading 420 mods:",
            "[20:42:04] [Render thread/INFO]: OpenGL Vendor: NVIDIA Corporation",
            "[20:42:05] [Render thread/WARN]: Unable to play empty soundEvent: minecraft:music.menu",
            "[20:42:06] [Render thread/INFO]: Backend library: LWJGL version 3.3.3 glfw");

    @BeforeEach
    void avant() throws Exception {
        jeu = Files.createTempDirectory("nyle-fin-jeu");
        sortie = Files.createTempFile("nyle-sortie", ".log");
        debut = System.currentTimeMillis();
    }

    @Test
    void codeZero_rienADire() throws Exception {
        Files.writeString(sortie, JOURNAL_NORMAL);
        assertNull(FinDuJeu.analyser(0, sortie, jeu, debut));
    }

    @Test
    void journalNormal_coupe_pasDeFauxConseil() throws Exception {
        Files.writeString(sortie, JOURNAL_NORMAL);
        FinDuJeu f = FinDuJeu.analyser(1, sortie, jeu, debut);
        assertNotNull(f);
        assertTrue(f.message().startsWith("Le jeu s'est arrêté pendant le chargement (code 1)"), f.message());
        assertFalse(f.message().contains("carte graphique"), "les lignes INFO « OpenGL »/« glfw » ne comptent pas");
        assertEquals(sortie.getFileName().toString(), f.fichier());
    }

    @Test
    void apresLeSon_pasPendantLeChargement() throws Exception {
        Files.writeString(sortie, JOURNAL_NORMAL + "\n[20:42:07] [Sound engine/INFO]: Sound engine started\n");
        FinDuJeu f = FinDuJeu.analyser(137, sortie, jeu, debut);
        assertTrue(f.message().startsWith("Le jeu s'est arrêté (code 137)"), f.message());
    }

    @Test
    void finDeSortie_memoire() throws Exception {
        Files.writeString(sortie, JOURNAL_NORMAL + "\njava.lang.OutOfMemoryError: Java heap space\n");
        FinDuJeu f = FinDuJeu.analyser(-1, sortie, jeu, debut);
        assertTrue(f.message().contains("manqué de mémoire"), f.message());
    }

    @Test
    void hsErr_recent_prioritaire_etAncienIgnore() throws Exception {
        Files.writeString(sortie, JOURNAL_NORMAL);
        Path ancien = jeu.resolve("hs_err_pid1.log");
        Files.writeString(ancien, "# A fatal error has been detected by the Java Runtime Environment");
        Files.setLastModifiedTime(ancien, FileTime.fromMillis(debut - 3_600_000));
        FinDuJeu sans = FinDuJeu.analyser(1, sortie, jeu, debut);
        assertEquals(sortie.getFileName().toString(), sans.fichier(), "hs_err d'un lancement précédent : ignoré");

        Files.writeString(jeu.resolve("hs_err_pid42.log"), "#\n# A fatal error has been detected by the Java Runtime "
                + "Environment:\n#  EXCEPTION_ACCESS_VIOLATION (0xc0000005)\n");
        FinDuJeu f = FinDuJeu.analyser(1, sortie, jeu, debut);
        assertEquals("hs_err_pid42.log", f.fichier());
        assertEquals(jeu.toAbsolutePath(), f.dossier());
        assertTrue(f.message().contains("pilote"), f.message());
    }

    @Test
    void rapportDePlantage_sansSesDetailsSysteme() throws Exception {
        Files.writeString(sortie, JOURNAL_NORMAL);
        Path rapports = Files.createDirectories(jeu.resolve("crash-reports"));
        Files.writeString(rapports.resolve("crash-2026-12-12_20.00.00-client.txt"), String.join("\n",
                "---- Minecraft Crash Report ----", "Description: Ticking entity", "",
                "java.lang.IllegalStateException: quelque chose", "\tat net.minecraft.class_1.a(class_1.java:1)", "",
                "-- System Details --", "Backend API: OpenGL 4.6 glfw"));
        FinDuJeu f = FinDuJeu.analyser(-1, sortie, jeu, debut);
        assertEquals("crash-2026-12-12_20.00.00-client.txt", f.fichier());
        assertFalse(f.message().contains("carte graphique"), f.message());
        assertTrue(f.message().startsWith("Le jeu a planté (code -1)"), f.message());
        assertTrue(f.message().contains("IllegalStateException: quelque chose"), f.message());
    }

    @Test
    void lireFin_neLitQueLaFin() throws Exception {
        String gros = "x".repeat(FinDuJeu.FIN_OCTETS * 3) + "\nFIN";
        Files.writeString(sortie, gros);
        String fin = FinDuJeu.lireFin(sortie);
        assertEquals(FinDuJeu.FIN_OCTETS, fin.length());
        assertTrue(fin.endsWith("FIN"));
    }

    @Test
    void sortieAbsente_messageQuandMeme() {
        FinDuJeu f = FinDuJeu.analyser(1, jeu.resolve("absent.log"), jeu, debut);
        assertNotNull(f);
        assertTrue(f.message().contains("(code 1)"));
    }
}
