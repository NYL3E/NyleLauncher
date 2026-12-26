package fr.nylerp.launcher.auth;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.litarvan.openauth.microsoft.MicrosoftAuthenticator;
import fr.nylerp.launcher.auth.ConnexionImpossible.Motif;
import fr.nylerp.launcher.config.AppPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * La page de connexion de Microsoft dans une fenêtre d'Edge ou de Chrome que le launcher ouvre et referme.
 *
 * <p>Même page et même demande que la page intégrée, sans le moteur web de JavaFX : mot de passe, code reçu par e-mail, double
 * authentification et comptes de famille s'y font comme d'habitude. Le navigateur démarre sur un dossier vide, effacé ensuite :
 * rien n'est lu ni écrit dans celui du joueur. Microsoft finit sur une adresse que le launcher lit lui-même, dans la liste des
 * onglets que le navigateur donne à celui qui l'a démarré (127.0.0.1, port au hasard, le temps de la connexion) ; le joueur n'a
 * rien à recopier, et Microsoft demande justement de ne jamais le faire.
 */
public final class FenetreNavigateur {

    private static final Logger LOG = LoggerFactory.getLogger(FenetreNavigateur.class);

    private static final String FIN = MicrosoftAuthenticator.MICROSOFT_REDIRECTION_ENDPOINT;
    private static final String DOSSIER = "fenetre-microsoft-";
    /** Le temps laissé au navigateur pour démarrer sur un dossier neuf (disque lent, antivirus). */
    private static final long DEMARRAGE_NS = TimeUnit.SECONDS.toNanos(40);
    /** La page de fin efface son adresse au bout de trois secondes. */
    private static final long PAUSE_MS = 250;

    /** La page à ouvrir, en laissant choisir le compte. Remplacée par les essais, qui vont au bout sans compte. */
    static Supplier<String> page = () -> MicrosoftAuth.pageDeConnexion() + "&prompt=select_account";

    private static volatile boolean impossible;

    /** Un navigateur utilisable est là, et il ne vient pas de refuser de s'ouvrir. */
    public static boolean disponible() { return !impossible && navigateur() != null; }

    /** {@link Motif#ANNULEE} si le joueur ferme la fenêtre, {@link Motif#SANS_FENETRE} si elle ne s'ouvre pas. */
    public static CompletableFuture<Account> ouvrir() {
        CompletableFuture<Account> compte = new CompletableFuture<>();
        Thread t = new Thread(() -> {
            try {
                compte.complete(MicrosoftAuth.depuisAdresse(adresseDeFin(navigateur(), page.get(), compte::isDone)));
            } catch (Throwable e) {
                ConnexionImpossible c = ConnexionImpossible.de(e);
                if (c.motif == Motif.SANS_FENETRE) impossible = true;
                LOG.info("Fenêtre Microsoft : arrêtée, {} ({})", c.motif, c.getMessage());
                compte.completeExceptionally(c);
            }
        }, "nyle-fenetre-microsoft");
        t.setDaemon(true);
        t.start();
        return compte;
    }

    // ── La fenêtre ───────────────────────────────────────────────────────────────────────────────

    static String adresseDeFin(Path navigateur, String page, BooleanSupplier abandon) throws Exception {
        if (navigateur == null) throw new ConnexionImpossible(Motif.SANS_FENETRE, "ni Edge ni Chrome");
        balayer();
        Path dossier = Files.createTempDirectory(AppPaths.launcherState(), DOSSIER);
        LOG.info("Fenêtre Microsoft : ouverture dans {}", navigateur.getFileName());
        Process[] lance = new Process[1];
        Thread menage = new Thread(() -> { fermer(lance[0], port(dossier)); effacer(dossier, 12); }, "nyle-fenetre-microsoft-menage");
        Runtime.getRuntime().addShutdownHook(menage);            // le launcher quitté fenêtre ouverte : elle part avec lui
        try {
            lance[0] = new ProcessBuilder(navigateur.toString(), "--app=" + page, "--user-data-dir=" + dossier, "--remote-debugging-port=0",
                    "--no-first-run", "--no-default-browser-check", "--disable-background-mode", "--window-size=520,740")
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            int port;
            for (long fin = System.nanoTime() + DEMARRAGE_NS; (port = port(dossier)) == 0; Thread.sleep(100)) {
                if (abandon.getAsBoolean()) throw new ConnexionImpossible(Motif.ANNULEE, "abandonnée");
                if (System.nanoTime() > fin) throw new ConnexionImpossible(Motif.SANS_FENETRE, "le navigateur n'a pas démarré");
            }
            return suivre(port, abandon);
        } catch (IOException e) {
            throw new ConnexionImpossible(Motif.SANS_FENETRE, e.toString(), e);
        } finally {
            try {
                if (Runtime.getRuntime().removeShutdownHook(menage)) menage.start();       // à côté : le joueur n'attend pas le ménage
            } catch (IllegalStateException leLauncherSArrete) { }
        }
    }

    /** Regarde l'adresse de la fenêtre jusqu'à la page de fin. */
    static String suivre(int port, BooleanSupplier abandon) throws InterruptedException {
        boolean montree = false;
        for (int absente = 0; ; Thread.sleep(PAUSE_MS)) {
            if (abandon.getAsBoolean()) throw new ConnexionImpossible(Motif.ANNULEE, "abandonnée");
            List<String> adresses = pages(port);
            for (String a : adresses) {
                montree |= a.startsWith("http");
                if (!a.startsWith(FIN)) continue;
                if (a.contains("access_token=")) { LOG.info("Fenêtre Microsoft : connexion faite"); return a; }
                if (a.contains("error=access_denied")) throw new ConnexionImpossible(Motif.REFUSEE, "refusée par le joueur");
                if (a.contains("error=")) throw new ConnexionImpossible(Motif.ERREUR, "réponse de Microsoft : " + a.replaceAll(".*[?&#]error=([^&]*).*", "$1"));
            }
            absente = adresses.isEmpty() ? absente + 1 : 0;
            if (absente * PAUSE_MS >= 1000)                      // plus aucune page depuis une seconde
                throw montree ? new ConnexionImpossible(Motif.ANNULEE, "fenêtre fermée")
                              : new ConnexionImpossible(Motif.SANS_FENETRE, "fermée avant d'avoir montré la page");
        }
    }

    /**
     * Le port que le navigateur écrit dans son dossier quand il est prêt ; 0 avant. On ne se fie qu'à lui : le processus démarré
     * peut s'arrêter aussitôt pour se relancer sans les droits d'administrateur.
     */
    private static int port(Path dossier) {
        try {
            String[] l = Files.readString(dossier.resolve("DevToolsActivePort")).split("\\R");
            return l.length >= 2 ? Integer.parseInt(l[0].trim()) : 0;          // deux lignes : il a fini d'écrire
        } catch (IOException | NumberFormatException pasEncore) {
            return 0;
        }
    }

    /** Les adresses des pages ouvertes ; vide si le navigateur ne répond plus. */
    private static List<String> pages(int port) {
        try {
            List<String> pages = new ArrayList<>();
            for (JsonElement e : JsonParser.parseString(demander(port, "/json/list")).getAsJsonArray()) {
                JsonObject o = e.getAsJsonObject();
                if ("page".equals(o.get("type").getAsString())) pages.add(o.get("url").getAsString());
            }
            return pages;
        } catch (IOException | RuntimeException muet) {
            return List.of();
        }
    }

    private static String demander(int port, String chemin) throws IOException {
        HttpURLConnection c = (HttpURLConnection) URI.create("http://127.0.0.1:" + port + chemin).toURL().openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(1000);
        c.setReadTimeout(3000);
        try (InputStream in = c.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Le navigateur se ferme lui-même, avec tout ce qu'il a lancé ; s'il ne le fait pas, on arrête celui qu'on a démarré. */
    private static void fermer(Process p, int port) {
        if (port != 0) try {
            String controle = JsonParser.parseString(demander(port, "/json/version")).getAsJsonObject().get("webSocketDebuggerUrl").getAsString();
            HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create(controle), new WebSocket.Listener() { }).get(3, TimeUnit.SECONDS)
                    .sendText("{\"id\":1,\"method\":\"Browser.close\"}", true).get(3, TimeUnit.SECONDS);
        } catch (Exception dejaParti) { }
        try {
            if (p == null || p.waitFor(3, TimeUnit.SECONDS)) return;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        p.descendants().forEach(ProcessHandle::destroy);
        p.destroy();
    }

    // ── Le dossier du navigateur ─────────────────────────────────────────────────────────────────

    /** Il reste verrouillé un instant après la fermeture ; ce qui résiste est repris à l'ouverture suivante. */
    private static void effacer(Path dossier, int essais) {
        for (int i = 0; i < essais && Files.exists(dossier); i++) {
            try (Stream<Path> s = Files.walk(dossier)) {
                for (Path f : s.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(f);
            } catch (IOException | RuntimeException occupe) {
                try { Thread.sleep(250); } catch (InterruptedException e) { return; }
            }
        }
    }

    private static void balayer() {
        try (DirectoryStream<Path> restes = Files.newDirectoryStream(AppPaths.launcherState(), DOSSIER + "*")) {
            for (Path r : restes) effacer(r, 1);
        } catch (IOException e) {
            LOG.info("Fenêtre Microsoft : anciens dossiers non relus ({})", e.toString());
        }
    }

    // ── Le navigateur ────────────────────────────────────────────────────────────────────────────

    /** Edge d'abord sous Windows (toujours là, permis aux comptes enfants), Chrome d'abord ailleurs ; {@code null} si aucun. */
    static Path navigateur() {
        for (String c : candidats()) {
            Path p = Path.of(c);
            if (Files.isExecutable(p)) return p;
        }
        return null;
    }

    private static List<String> candidats() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        List<String> l = new ArrayList<>();
        if (os.contains("win")) {
            for (String exe : List.of("\\Microsoft\\Edge\\Application\\msedge.exe", "\\Google\\Chrome\\Application\\chrome.exe",
                    "\\BraveSoftware\\Brave-Browser\\Application\\brave.exe"))
                for (String base : List.of("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA"))
                    if (System.getenv(base) != null) l.add(System.getenv(base) + exe);
        } else if (os.contains("mac")) {
            for (String app : List.of("Google Chrome", "Microsoft Edge", "Brave Browser"))
                for (String base : List.of("", System.getProperty("user.home")))
                    l.add(base + "/Applications/" + app + ".app/Contents/MacOS/" + app);
        } else {
            for (String exe : List.of("google-chrome-stable", "google-chrome", "microsoft-edge-stable", "microsoft-edge", "brave-browser", "chromium", "chromium-browser"))
                l.add("/usr/bin/" + exe);
        }
        return l;
    }

    private FenetreNavigateur() { }
}
