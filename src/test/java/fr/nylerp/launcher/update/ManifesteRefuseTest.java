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
import java.util.LinkedHashMap;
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
 * Un manifeste publié par erreur — vide, coupé, sans version, amputé — ne touche jamais à l'installation du joueur (accident du
 * 22/12/2026 : un manifeste sans fichier en ligne pendant 45 secondes). Vrai serveur HTTP local, vraie synchronisation.
 */
@Timeout(60)
class ManifesteRefuseTest {

    private static final Gson GSON = new Gson();
    private static final List<String> MODS = List.of("sodium-0.6.jar", "lithium-0.15.jar", "voicechat-2.6.jar", "nyleacces-0.1.jar", "fabric-api-0.116.jar", "modernfix-5.25.jar");

    private String vraiDossier;
    private HttpServer serveur;
    private volatile String publie;
    private final List<String> demandes = new CopyOnWriteArrayList<>();
    private final List<String> messages = new CopyOnWriteArrayList<>();

    @BeforeEach
    void installer() throws Exception {
        vraiDossier = System.getProperty("user.home");
        System.setProperty("user.home", Files.createTempDirectory("nyle-manifeste").toString());
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serveur.createContext("/", e -> {
            String chemin = e.getRequestURI().getPath();
            byte[] d = chemin.equals("/manifest.json") ? publie.getBytes(StandardCharsets.UTF_8) : contenu(chemin.substring(1));
            if (!chemin.equals("/manifest.json")) demandes.add(chemin);
            e.sendResponseHeaders(200, d.length == 0 ? -1 : d.length);
            try (var o = e.getResponseBody()) { if (d.length > 0) o.write(d); }
        });
        serveur.start();
        ModpackUpdater.manifestBaseUrl = "http://127.0.0.1:" + serveur.getAddress().getPort() + "/manifest.json";

        // un joueur installé : le pack, un mod à lui, ses réglages
        publie = manifeste("v1", MODS, false);
        synchroniser();
        Files.write(mods().resolve("mon-mod-a-moi.jar"), contenu("le mien"));
        Files.writeString(AppPaths.gameDir().resolve("options.txt"), "fov:0.5\n");
        demandes.clear();
        messages.clear();
    }

    @AfterEach
    void ranger() {
        serveur.stop(0);
        System.setProperty("user.home", vraiDossier);
        ModpackUpdater.manifestBaseUrl = null;
    }

    /** Un vrai jar, toujours le même pour un nom donné : un fichier illisible serait retiré comme téléchargement abîmé. */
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

    private String manifeste(String version, List<String> mods, boolean voulue) throws IOException {
        List<Map<String, Object>> fichiers = new ArrayList<>();
        for (String m : mods) {
            Path t = Files.createTempFile("nyle", ".bin");
            Files.write(t, contenu(m));
            fichiers.add(Map.of("path", "mods/" + m, "sha256", Hashing.sha256(t), "size", contenu(m).length,
                    "url", "http://127.0.0.1:" + serveur.getAddress().getPort() + "/" + m));
            Files.delete(t);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        if (version != null) m.put("version", version);
        m.put("mcVersion", "1.21.1");
        m.put("loader", Map.of("type", "fabric", "version", "0.19.3"));
        if (voulue) m.put("reductionVoulue", true);
        m.put("files", fichiers);
        return GSON.toJson(m);
    }

    private void synchroniser() throws IOException {
        new ModpackUpdater(new ModpackUpdater.Listener() {
            @Override public void onStatus(String ligne) { messages.add(ligne); }
            @Override public void onProgress(int d, int t, long bd, long bt) { }
        }).sync();
    }

    private static Path mods() { return AppPaths.gameDir().resolve("mods"); }

    private static Set<String> presents() throws IOException {
        try (Stream<Path> l = Files.list(mods())) { return l.map(p -> p.getFileName().toString()).collect(Collectors.toCollection(TreeSet::new)); }
    }

    /** Rien n'a bougé : ni les mods, ni la liste gardée, ni le registre ; et l'écran n'annonce pas de mise à jour. */
    private void installationIntacte(String erreur) throws IOException {
        publie = erreur;
        String gardee = Files.readString(AppPaths.manifestCache()), registre = Files.readString(AppPaths.gameDir().resolve(".nyle_managed_mods"));
        synchroniser();
        Set<String> attendus = new TreeSet<>(MODS);
        attendus.add("mon-mod-a-moi.jar");
        assertEquals(attendus, presents());
        assertEquals(gardee, Files.readString(AppPaths.manifestCache()), "la dernière bonne liste reste la référence");
        assertEquals(registre, Files.readString(AppPaths.gameDir().resolve(".nyle_managed_mods")));
        assertEquals("fov:0.5\n", Files.readString(AppPaths.gameDir().resolve("options.txt")));
        assertTrue(demandes.isEmpty(), "rien à télécharger : " + demandes);
        assertFalse(ModpackUpdater.hasUpdate(), "une publication ratée n'est pas une mise à jour");
        assertTrue(ModpackUpdater.lastCheckFailed());
    }

    @Test void aucunFichier() throws Exception { installationIntacte(manifeste("v2", List.of(), false)); }

    @Test void fichierDeZeroOctet() throws Exception { installationIntacte(""); }

    @Test void jsonCoupeEnRoute() throws Exception { String m = manifeste("v2", MODS, false); installationIntacte(m.substring(0, m.length() / 2)); }

    @Test void sansVersion() throws Exception { installationIntacte(manifeste(null, MODS, false)); }

    @Test void entreeSansAdresse() throws Exception { installationIntacte(manifeste("v2", MODS, false).replaceFirst("\"url\":\"[^\"]*\"", "\"url\":\"\"")); }

    @Test void amputeDePlusDeLaMoitie() throws Exception { installationIntacte(manifeste("v2", MODS.subList(0, 2), false)); }

    @Test void uneGrandeReductionAnnonceePasse() throws Exception {
        publie = manifeste("v2", MODS.subList(0, 2), true);
        assertTrue(ModpackUpdater.hasUpdate());
        synchroniser();
        assertEquals(new TreeSet<>(List.of("sodium-0.6.jar", "lithium-0.15.jar", "mon-mod-a-moi.jar")), presents());
    }

    @Test void unRetraitOrdinairePasse() throws Exception {
        publie = manifeste("v2", MODS.subList(0, 4), false);
        assertTrue(ModpackUpdater.hasUpdate());
        synchroniser();
        assertEquals(new TreeSet<>(List.of("sodium-0.6.jar", "lithium-0.15.jar", "voicechat-2.6.jar", "nyleacces-0.1.jar", "mon-mod-a-moi.jar")), presents());
    }

    @Test void unModAbimeSeRepareMalgreLaPublicationRatee() throws Exception {
        Files.delete(mods().resolve("sodium-0.6.jar"));
        publie = "";
        synchroniser();
        assertTrue(presents().contains("sodium-0.6.jar"), "la liste gardée sert encore à réparer");
    }

    @Test void premiereInstallation_erreurClaireSansRienEcrire() throws Exception {
        System.setProperty("user.home", Files.createTempDirectory("nyle-neuf").toString());
        publie = manifeste("v2", List.of(), false);
        IOException e = assertThrows(IOException.class, this::synchroniser);
        assertTrue(e.getMessage().contains("Réessaie"), e.getMessage());
        assertFalse(Files.exists(AppPaths.manifestCache()));
    }

    /** Un joueur passé par une version sans cette protection garde la liste vide : la suivante doit le remettre d'aplomb. */
    @Test void uneListeVideDejaGardeeNeBloquePas() throws Exception {
        for (String m : MODS) Files.delete(mods().resolve(m));
        Files.writeString(AppPaths.manifestCache(), manifeste("v2", List.of(), false));
        Files.writeString(AppPaths.gameDir().resolve(".nyle_managed_mods"), "");
        publie = manifeste("v3", MODS, false);
        assertTrue(ModpackUpdater.hasUpdate());
        synchroniser();
        assertTrue(presents().containsAll(MODS));
    }
}
