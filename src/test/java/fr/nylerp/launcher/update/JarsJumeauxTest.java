package fr.nylerp.launcher.update;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import fr.nylerp.launcher.config.AppPaths;
import fr.nylerp.launcher.util.Hashing;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Deux jars d'un même pack qui ne diffèrent que par un numéro restent tous les deux (24/12/2026 : {@code nyleminijeux-vues-1} et
 * {@code -2} s'effaçaient l'un l'autre à chaque « Jouer », et 13 ou 40 cartes perdaient leur aperçu). Une vraie ancienne version
 * d'un mod, elle, part toujours. Vrai serveur HTTP local, vraie synchronisation.
 */
@Timeout(60)
class JarsJumeauxTest {

    private static final List<String> PACK = List.of("sodium-0.6.12.jar", "nyleminijeux-0.6.4.jar", "nyleminijeux-vues-1.jar", "nyleminijeux-vues-2.jar");

    private String vraiDossier;
    private HttpServer serveur;
    private volatile String publie;
    private final List<String> demandes = new CopyOnWriteArrayList<>();

    @BeforeEach
    void installer() throws Exception {
        vraiDossier = System.getProperty("user.home");
        System.setProperty("user.home", Files.createTempDirectory("nyle-jumeaux").toString());
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/", e -> {
            String nom = e.getRequestURI().getPath().substring(1);
            byte[] d = nom.equals("manifest.json") ? publie.getBytes(StandardCharsets.UTF_8) : contenu(nom);
            if (!nom.equals("manifest.json")) demandes.add(nom);
            e.sendResponseHeaders(200, d.length);
            try (var o = e.getResponseBody()) { o.write(d); }
        });
        serveur.start();
        ModpackUpdater.manifestBaseUrl = "http://127.0.0.1:" + serveur.getAddress().getPort() + "/manifest.json";
        publie = manifeste("v1", PACK);
        jouer();
        demandes.clear();
    }

    @AfterEach
    void ranger() {
        serveur.stop(0);
        System.setProperty("user.home", vraiDossier);
        ModpackUpdater.manifestBaseUrl = null;
    }

    private static byte[] contenu(String nom) throws IOException {
        var o = new ByteArrayOutputStream();
        try (var z = new ZipOutputStream(o)) {
            var e = new ZipEntry("fabric.mod.json");
            e.setTime(1_700_000_000_000L);
            z.putNextEntry(e);
            z.write(("{\"id\":\"" + nom + "\"}").getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
        return o.toByteArray();
    }

    private String manifeste(String version, List<String> mods) throws IOException {
        List<Map<String, Object>> fichiers = new ArrayList<>();
        for (String m : mods) {
            Path t = Files.createTempFile("nyle", ".bin");
            Files.write(t, contenu(m));
            fichiers.add(Map.of("path", "mods/" + m, "sha256", Hashing.sha256(t), "size", contenu(m).length,
                    "url", "http://127.0.0.1:" + serveur.getAddress().getPort() + "/" + m));
            Files.delete(t);
        }
        return new Gson().toJson(Map.of("version", version, "mcVersion", "1.21.1", "loader", Map.of("type", "fabric", "version", "0.19.3"), "files", fichiers));
    }

    private static void jouer() throws IOException {
        new ModpackUpdater(new ModpackUpdater.Listener() {
            @Override public void onStatus(String ligne) { }
            @Override public void onProgress(int d, int t, long bd, long bt) { }
        }).sync();
    }

    private static Path mod(String nom) { return AppPaths.gameDir().resolve("mods").resolve(nom); }

    private static Set<String> presents() throws IOException {
        try (Stream<Path> l = Files.list(AppPaths.gameDir().resolve("mods"))) { return l.map(p -> p.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new)); }
    }

    @Test void lesDeuxRestentAChaquePartie() throws Exception {
        assertEquals(new TreeSet<>(PACK), presents(), "à l'installation");
        for (int partie = 2; partie <= 5; partie++) {
            jouer();
            assertEquals(new TreeSet<>(PACK), presents(), "partie " + partie);
        }
        assertTrue(demandes.isEmpty(), "rien à retélécharger : " + demandes);
    }

    @Test void lUnDesDeuxManque_lAutreNeBougePas() throws Exception {
        for (String perdu : List.of("nyleminijeux-vues-1.jar", "nyleminijeux-vues-2.jar")) {
            Files.delete(mod(perdu));
            jouer();
            assertEquals(new TreeSet<>(PACK), presents(), perdu + " revient");
        }
        assertEquals(List.of("nyleminijeux-vues-1.jar", "nyleminijeux-vues-2.jar"), demandes, "seul celui qui manquait se télécharge");
    }

    /** Le registre des mods installés peut manquer : c'est alors au seul nom qu'on reconnaît une ancienne version. */
    @Test void uneAncienneVersionPartToujours() throws Exception {
        Files.write(mod("nyleminijeux-vues-0.jar"), contenu("nyleminijeux-vues-0.jar"));
        Files.write(mod("sodium-0.5.0.jar"), contenu("sodium-0.5.0.jar"));
        Files.write(mod("un-mod-a-moi-1.0.jar"), contenu("un-mod-a-moi-1.0.jar"));
        Files.deleteIfExists(AppPaths.gameDir().resolve(".nyle_managed_mods"));
        List<String> suivant = List.of("sodium-0.6.13.jar", "nyleminijeux-0.6.5.jar", "nyleminijeux-vues-1.jar", "nyleminijeux-vues-2.jar");
        publie = manifeste("v2", suivant);
        jouer();
        Set<String> attendus = new TreeSet<>(suivant);
        attendus.add("un-mod-a-moi-1.0.jar");
        assertEquals(attendus, presents());
    }
}
