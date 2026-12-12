package fr.nylerp.launcher.update;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import fr.nylerp.launcher.config.AppPaths;
import fr.nylerp.launcher.config.Settings;
import fr.nylerp.launcher.util.Hashing;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Réglages abîmés (12/12/2026) : un fichier « première installation » plein d'octets nuls est remis d'après le pack. */
class ReglagesAbimesTest {

    private String realHome;
    private Path dossier;
    private HttpServer serveur;

    @BeforeEach
    void avant() throws Exception {
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", Files.createTempDirectory("nyle-abimes-home").toString());
        reset();
        dossier = Files.createTempDirectory("nyle-abimes");
    }

    @AfterEach
    void apres() throws Exception {
        if (serveur != null) serveur.stop(0);
        ModpackUpdater.manifestBaseUrl = null;
        System.setProperty("user.home", realHome);
        reset();
    }

    private static void reset() throws Exception {
        Field f = Settings.class.getDeclaredField("current");
        f.setAccessible(true);
        f.set(null, null);
    }

    private Path ecrire(String nom, byte[] contenu) throws Exception {
        Path p = dossier.resolve(nom);
        Files.write(p, contenu);
        return p;
    }

    @Test
    void regles() throws Exception {
        assertTrue(ReglagesAbimes.abime(ecrire("a.json", new byte[4096])), "tout nul");
        assertTrue(ReglagesAbimes.abime(ecrire("a.bin", new byte[10])), "tout nul, toute extension");
        byte[] demi = "{\"a\":1}".getBytes(StandardCharsets.UTF_8);
        byte[] avecNuls = new byte[demi.length + 20];
        System.arraycopy(demi, 0, avecNuls, 0, demi.length);
        assertTrue(ReglagesAbimes.abime(ecrire("b.toml", avecNuls)), "texte + octets nuls");
        assertFalse(ReglagesAbimes.abime(ecrire("b.emotecraft", avecNuls)), "binaire non texte : seulement si tout nul");
        assertFalse(ReglagesAbimes.abime(ecrire("c.json", new byte[0])), "vide : jamais");
        assertFalse(ReglagesAbimes.abime(ecrire("d.json", demi)), "sain");
        assertFalse(ReglagesAbimes.abime(ecrire("e.txt",
                concat(new byte[]{(byte) 0xFF, (byte) 0xFE}, "réglage".getBytes(StandardCharsets.UTF_16LE)))),
                "UTF-16 avec marque");
        assertFalse(ReglagesAbimes.abime(dossier.resolve("absent.json")));
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    @Test
    @Timeout(60)
    void synchronisation_remetLeFichierAbime_garderLesChoixDuJoueur() throws Exception {
        byte[] pack = "afk=true\n".getBytes(StandardCharsets.UTF_8);
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + serveur.getAddress().getPort();
        Map<String, Object> e1 = Map.of("path", "config/abime.properties", "sha256", Hashing.sha256(pack),
                "size", pack.length, "url", base + "/f", "firstInstallOnly", true);
        Map<String, Object> e2 = Map.of("path", "config/choix.properties", "sha256", Hashing.sha256(pack),
                "size", pack.length, "url", base + "/f", "firstInstallOnly", true);
        Map<String, Object> e3 = Map.of("path", "config/vide.properties", "sha256", Hashing.sha256(pack),
                "size", pack.length, "url", base + "/f", "firstInstallOnly", true);
        byte[] m = new Gson().toJson(Map.of("version", "essai", "mcVersion", "1.21.1", "files", List.of(e1, e2, e3)))
                .getBytes(StandardCharsets.UTF_8);
        serveur.createContext("/manifest.json", ex -> { ex.sendResponseHeaders(200, m.length); try (var o = ex.getResponseBody()) { o.write(m); } });
        serveur.createContext("/f", ex -> { ex.sendResponseHeaders(200, pack.length); try (var o = ex.getResponseBody()) { o.write(pack); } });
        serveur.start();
        ModpackUpdater.manifestBaseUrl = base + "/manifest.json";

        Path config = Files.createDirectories(AppPaths.gameDir().resolve("config"));
        Files.write(config.resolve("abime.properties"), new byte[2048]);
        Files.writeString(config.resolve("choix.properties"), "afk=false\n");
        Files.write(config.resolve("vide.properties"), new byte[0]);

        new ModpackUpdater(new ModpackUpdater.Listener() {
            @Override public void onStatus(String line) { }
            @Override public void onProgress(int d, int t, long b, long bt) { }
        }).sync();

        assertArrayEquals(pack, Files.readAllBytes(config.resolve("abime.properties")), "abîmé : remis d'après le pack");
        assertEquals("afk=false\n", Files.readString(config.resolve("choix.properties")), "choix du joueur : gardé");
        assertEquals(0, Files.size(config.resolve("vide.properties")), "vide : gardé tel quel");
    }
}
