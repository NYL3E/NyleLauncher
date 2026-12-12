package fr.nylerp.launcher.update;

import com.google.gson.Gson;
import com.sun.net.httpserver.HttpServer;
import fr.nylerp.launcher.config.AppPaths;
import fr.nylerp.launcher.config.ModeDeJeu;
import fr.nylerp.launcher.config.Settings;
import fr.nylerp.launcher.util.Hashing;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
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
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Nvidium désactivable (owner 12/12/2026) : le jar reste dans le manifeste du pack pokényle, mais le
 * launcher, réglage coupé, ne l'installe pas et le retire de mods/ — à la synchronisation, à la
 * suivante, après une « réparation », et il revient quand on rallume. Le serveur HTTP local sert un
 * manifeste de deux jars ; {@code user.home} est un dossier jetable.
 */
class NvidiumRefusTest {

    private static final String NVIDIUM = "nvidium-0.4.1-beta10-1.21-1.21.1.jar";
    private static final String SODIUM = "sodium-fabric-0.6.13+mc1.21.1.jar";

    private String realHome;
    private HttpServer serveur;
    private final List<String> telecharges = new CopyOnWriteArrayList<>();

    @BeforeEach
    void avant() throws Exception {
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", Files.createTempDirectory("nyle-nvidium-home").toString());
        reset();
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

    @Test
    void defautAllume_etCleAbsenteAllumee() {
        assertTrue(Settings.get().nvidium, "défaut : allumé (comportement d'avant)");
        assertTrue(new Gson().fromJson("{\"modeDeJeu\":\"pokenyle\"}", Settings.class).nvidium,
                "ancien settings.json sans la clé : allumé");
        assertFalse(OptionalMods.refuse("mods/" + NVIDIUM, ModeDeJeu.POKENYLE));
    }

    @Test
    void refus_parPrefixe_enPokenyleSeulement() {
        Settings.get().nvidium = false;
        assertTrue(OptionalMods.refuse("mods/" + NVIDIUM, ModeDeJeu.POKENYLE));
        assertTrue(OptionalMods.refuse("mods/nvidium-0.5.0-1.21.1.jar", ModeDeJeu.POKENYLE), "autre version");
        assertTrue(OptionalMods.refuse("mods\\" + NVIDIUM, ModeDeJeu.POKENYLE), "séparateur Windows");
        assertFalse(OptionalMods.refuse("mods/" + SODIUM, ModeDeJeu.POKENYLE));
        assertFalse(OptionalMods.refuse("config/nvidium.json", ModeDeJeu.POKENYLE), "seulement mods/");
        assertFalse(OptionalMods.refuse("mods/" + NVIDIUM, ModeDeJeu.NYLERP), "NyleRP : fichier ordinaire");
        assertFalse(OptionalMods.refuse(null, ModeDeJeu.POKENYLE));
    }

    @Test
    void retirerRefuses_neToucheQueNvidium() throws Exception {
        Path mods = Files.createTempDirectory("nyle-nvidium-mods");
        for (String n : new String[]{NVIDIUM, "nvidium-0.3.0.jar", SODIUM, "monmod.jar"}) Files.writeString(mods.resolve(n), n);
        assertEquals(0, OptionalMods.retirerRefuses(mods, ModeDeJeu.POKENYLE), "allumé : rien");
        Settings.get().nvidium = false;
        assertEquals(0, OptionalMods.retirerRefuses(mods, ModeDeJeu.NYLERP), "NyleRP : rien");
        assertEquals(2, OptionalMods.retirerRefuses(mods, ModeDeJeu.POKENYLE));
        assertFalse(Files.exists(mods.resolve(NVIDIUM)));
        assertFalse(Files.exists(mods.resolve("nvidium-0.3.0.jar")));
        assertTrue(Files.exists(mods.resolve(SODIUM)));
        assertTrue(Files.exists(mods.resolve("monmod.jar")));
    }

    @Test
    @Timeout(60)
    void synchronisation_couper_reparer_rallumer() throws Exception {
        Settings.get().modeDeJeu = ModeDeJeu.POKENYLE.id;
        byte[] nv = "jar-nvidium".getBytes(StandardCharsets.UTF_8);
        byte[] so = "jar-sodium".getBytes(StandardCharsets.UTF_8);
        serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = serveur.getAddress().getPort();
        String base = "http://127.0.0.1:" + port;
        String manifeste = new Gson().toJson(Map.of(
                "version", "essai-1212", "mcVersion", "1.21.1",
                "files", List.of(entree("mods/" + NVIDIUM, nv, base + "/nv"), entree("mods/" + SODIUM, so, base + "/so"))));
        servir("/manifest.json", manifeste.getBytes(StandardCharsets.UTF_8));
        servir("/nv", nv);
        servir("/so", so);
        serveur.start();
        ModpackUpdater.manifestBaseUrl = base + "/manifest.json";
        Path mods = AppPaths.gameDir().resolve("mods");
        Path jar = mods.resolve(NVIDIUM);

        sync();                                                    // allumé
        assertTrue(Files.exists(jar));
        assertEquals(Hashing.sha256(nv), Hashing.sha256(jar));

        Settings.get().nvidium = false;                            // coupé
        telecharges.clear();
        sync();
        assertFalse(Files.exists(jar), "coupé : retiré à la synchronisation");
        assertTrue(Files.exists(mods.resolve(SODIUM)));
        sync();
        assertFalse(Files.exists(jar), "coupé : toujours absent à la synchronisation suivante");
        // « Réparer » (SettingsView) : caches et record effacés, puis sync + mods optionnels.
        Files.deleteIfExists(AppPaths.launcherState().resolve("hashcache.json"));
        Files.deleteIfExists(AppPaths.manifestCache());
        Files.deleteIfExists(AppPaths.gameDir().resolve(".nyle_managed_mods"));
        Files.writeString(jar, "remis-a-la-main");                 // même s'il revient par ailleurs
        sync();
        OptionalMods.applyAll();
        assertFalse(Files.exists(jar), "coupé : absent après la réparation");
        assertFalse(telecharges.contains("/nv"), "coupé : jamais retéléchargé " + telecharges);
        assertTrue(Files.readString(AppPaths.manifestCache()).contains(NVIDIUM), "le cache garde le manifeste entier");

        Settings.get().nvidium = true;                             // rallumé
        sync();
        assertTrue(Files.exists(jar), "rallumé : il revient");
        assertEquals(Hashing.sha256(nv), Hashing.sha256(jar));
    }

    private static Map<String, Object> entree(String chemin, byte[] contenu, String url) throws Exception {
        return Map.of("path", chemin, "sha256", Hashing.sha256(contenu), "size", contenu.length, "url", url);
    }

    private void servir(String chemin, byte[] contenu) {
        serveur.createContext(chemin, ex -> {
            telecharges.add(chemin);
            ex.sendResponseHeaders(200, contenu.length);
            try (var o = ex.getResponseBody()) { o.write(contenu); }
        });
    }

    private void sync() throws Exception {
        new ModpackUpdater(new ModpackUpdater.Listener() {
            @Override public void onStatus(String line) { }
            @Override public void onProgress(int d, int t, long b, long bt) { }
        }).sync();
    }

    @Test
    void ui_ligneNvidium() throws Exception {
        Path src = Path.of("src/main/java/fr/nylerp/launcher/ui/SettingsView.java");
        Assumptions.assumeTrue(Files.exists(src));
        String code = Files.readString(src);
        assertTrue(java.util.regex.Pattern.compile("lignes\\.add\\(optionalModRow\\(\\s*\"Nvidium \\(cartes NVIDIA\\)\"")
                .matcher(code).find(), "ligne Nvidium construite mais jamais ajoutée");
        assertTrue(code.contains("Settings.get().nvidium = v; Settings.get().save();"));
    }
}
