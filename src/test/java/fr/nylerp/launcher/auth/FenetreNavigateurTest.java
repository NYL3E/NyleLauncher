package fr.nylerp.launcher.auth;

import com.sun.net.httpserver.HttpServer;
import fr.nylerp.launcher.auth.ConnexionImpossible.Motif;
import fr.nylerp.launcher.config.AppPaths;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La fenêtre de Microsoft avec un faux navigateur : un script qui écrit son port, un serveur local qui donne les onglets. */
class FenetreNavigateurTest {

    private static final String CONNEXION = "https://login.live.com/oauth20_authorize.srf?client_id=x&redirect_uri=https%3a%2f%2flogin.live.com%2foauth20_desktop.srf";
    private static final String FIN = "https://login.live.com/oauth20_desktop.srf";

    @TempDir Path ici;
    private String maison;
    private HttpServer onglets;
    private final List<String> suite = Collections.synchronizedList(new ArrayList<>());
    private Path navigateur, arguments;

    @BeforeEach
    void preparer() throws Exception {
        Assumptions.assumeFalse(System.getProperty("os.name").toLowerCase().contains("win"));
        maison = System.setProperty("user.home", ici.toString());
        onglets = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        onglets.createContext("/json/list", e -> {
            String a = suite.size() > 1 ? suite.remove(0) : suite.get(0);
            byte[] b = (a.isEmpty() ? "[]" : "[{\"id\":\"P1\",\"type\":\"page\",\"url\":\"" + a + "\"},{\"id\":\"S1\",\"type\":\"service_worker\",\"url\":\"" + FIN + "#access_token=PAS-CELUI-LA\"}]")
                    .getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(200, b.length);
            e.getResponseBody().write(b);
            e.close();
        });
        onglets.start();
        arguments = ici.resolve("arguments.txt");
        navigateur = script("printf '%s\\n' \"$@\" > '" + arguments + "'\nfor a in \"$@\"; do case \"$a\" in --user-data-dir=*) d=\"${a#*=}\";; esac; done\n"
                + "echo session > \"$d/Cookies\"\nprintf '" + onglets.getAddress().getPort() + "\\n/devtools/browser/x' > \"$d/DevToolsActivePort\"\nexec sleep 60\n");
    }

    @AfterEach
    void rendre() {
        if (onglets != null) onglets.stop(0);
        if (maison != null) System.setProperty("user.home", maison);
    }

    private Path script(String corps) throws Exception {
        Path f = ici.resolve("navigateur-" + System.nanoTime() + ".sh");
        Files.writeString(f, "#!/bin/sh\n" + corps);
        assertTrue(f.toFile().setExecutable(true));
        return f;
    }

    private String adresse(BooleanSupplier abandon, String... pages) throws Exception {
        suite.addAll(List.of(pages));
        return FenetreNavigateur.adresseDeFin(navigateur, "https://exemple.invalid/page?a=1&b=2", abandon);
    }

    private Motif motif(String... pages) {
        return assertThrows(ConnexionImpossible.class, () -> adresse(() -> false, pages)).motif;
    }

    private static void attendre(BooleanSupplier fait, String quoi) throws InterruptedException {
        for (int i = 0; i < 120; i++) { if (fait.getAsBoolean()) return; Thread.sleep(50); }
        throw new AssertionError("toujours pas : " + quoi);
    }

    private long dossiers() {
        try (Stream<Path> s = Files.list(AppPaths.launcherState())) {
            return s.filter(p -> p.getFileName().toString().startsWith("fenetre-microsoft-")).count();
        } catch (Exception e) { throw new AssertionError(e); }
    }

    @Test
    void litLAdresseDeFinPuisRefermeEtEffaceTout() throws Exception {
        String fin = FIN + "#access_token=ACCES&token_type=bearer&refresh_token=SUITE";
        assertEquals(fin, adresse(() -> false, "about:blank", CONNEXION, CONNEXION, "https://account.live.com/proofs", fin));
        attendre(() -> dossiers() == 0, "le dossier du navigateur effacé");
        attendre(() -> ProcessHandle.current().descendants().findAny().isEmpty(), "le navigateur arrêté");
        List<String> a = Files.readAllLines(arguments);
        assertTrue(a.contains("--app=https://exemple.invalid/page?a=1&b=2") && a.contains("--remote-debugging-port=0"), a.toString());
        assertTrue(a.stream().anyMatch(x -> x.startsWith("--user-data-dir=" + ici)), "jamais le dossier du joueur : " + a);
    }

    @Test
    void fenetreFermeeParLeJoueur() { assertEquals(Motif.ANNULEE, motif("about:blank", CONNEXION, "")); }

    @Test
    void fenetrePartieAvantLaPage() { assertEquals(Motif.SANS_FENETRE, motif("about:blank", "")); }

    @Test
    void refuseeParLeJoueur() { assertEquals(Motif.REFUSEE, motif(CONNEXION, FIN + "?error=access_denied&error_description=The%20user%20has%20denied%20access")); }

    @Test
    void autreErreurDeMicrosoft() { assertEquals(Motif.ERREUR, motif(CONNEXION, FIN + "?error=server_error&lc=1036")); }

    @Test
    void abandonneeDepuisLeLauncher() throws Exception {
        AtomicBoolean fini = new AtomicBoolean();
        new Thread(() -> { try { Thread.sleep(900); } catch (InterruptedException e) { return; } fini.set(true); }).start();
        assertEquals(Motif.ANNULEE, assertThrows(ConnexionImpossible.class, () -> adresse(fini::get, CONNEXION)).motif);
        attendre(() -> dossiers() == 0 && ProcessHandle.current().descendants().findAny().isEmpty(), "tout parti");
    }

    @Test
    void navigateurAbsentOuIllisible() throws Exception {
        assertEquals(Motif.SANS_FENETRE, assertThrows(ConnexionImpossible.class, () -> FenetreNavigateur.adresseDeFin(null, "x", () -> false)).motif);
        Path casse = ici.resolve("casse");
        Files.writeString(casse, "ceci n'est pas un programme");
        assertEquals(Motif.SANS_FENETRE, assertThrows(ConnexionImpossible.class, () -> FenetreNavigateur.adresseDeFin(casse, "x", () -> false)).motif);
    }

    @Test
    void unDossierOublieEstRepris() throws Exception {
        Path oublie = AppPaths.launcherState().resolve("fenetre-microsoft-oubliee");
        Files.createDirectories(oublie.resolve("Default"));
        Files.writeString(oublie.resolve("Default").resolve("Cookies"), "session");
        motif(CONNEXION, "");
        assertTrue(Files.notExists(oublie));
    }
}
