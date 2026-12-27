package fr.nylerp.launcher.update;

import com.google.gson.JsonParser;
import fr.nylerp.launcher.update.DistantHorizonsDernier.Version;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Distant Horizons toujours à la dernière version (owner, 27/12/2026), sans jamais laisser le joueur sans jeu : aucun réseau ici, question et téléchargement donnés. */
class DistantHorizonsDernierTest {

    private static final String VIEUX = "DistantHorizons-2.4.5-b-1.21.1-fabric-neoforge.jar", NEUF = "DistantHorizons-3.6.0-1.21.1-fabric-neoforge.jar";
    private Path mods, source;

    @BeforeEach
    void avant() throws Exception {
        mods = Files.createTempDirectory("nyle-dh-mods");
        source = Files.createTempDirectory("nyle-dh-source").resolve("dh.jar");
        jar(source, "{\"depends\":{\"fabricloader\":\">=0.18.4\",\"minecraft\":[\"1.21\",\"1.21.1\"]},\"breaks\":{\"iris\":\"<=1.7.4\",\"vertigo\":\"*\"}}");
    }

    private static void jar(Path p, String fiche) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(p))) {
            z.putNextEntry(new ZipEntry("fabric.mod.json"));
            z.write(fiche.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private Version neuf() throws IOException { return new Version(NEUF, "https://cdn.modrinth.com/data/x", OptionalMods.sha512Hex(source)); }

    private void copie(String url, Path cible) throws IOException { Files.copy(source, cible); }

    private List<String> la() throws IOException {
        try (Stream<Path> s = Files.list(mods)) { return s.map(p -> p.getFileName().toString()).filter(n -> !n.equals(DistantHorizonsDernier.MARQUE)).sorted().toList(); }
    }

    @Test
    void laDerniereRemplaceLAncienne() throws Exception {
        Files.writeString(mods.resolve(VIEUX), "vieux");
        Files.writeString(mods.resolve("sodium.jar"), "x");
        Version v = neuf();
        DistantHorizonsDernier.appliquer(mods, true, () -> v, this::copie);
        assertEquals(List.of(NEUF, "sodium.jar"), la());
        DistantHorizonsDernier.appliquer(mods, true, () -> v, (u, c) -> fail("déjà à jour : rien à télécharger"));
        assertEquals(List.of(NEUF, "sodium.jar"), la());
        DistantHorizonsDernier.appliquer(mods, false, () -> fail("coupé : aucune question"), (u, c) -> fail("coupé : aucun téléchargement"));
        assertEquals(List.of("sodium.jar"), la());
    }

    @Test
    void modrinthMuet_celleQuiMarcheReste() throws Exception {
        Files.writeString(mods.resolve(VIEUX), "vieux");
        DistantHorizonsDernier.appliquer(mods, true, () -> null, (u, c) -> fail("rien à télécharger"));
        assertEquals(List.of(VIEUX), la());
    }

    @Test
    void premiereFoisSansReponse_laVersionDeSecours() throws Exception {
        String[] demande = new String[1];
        DistantHorizonsDernier.appliquer(mods, true, () -> null, (u, c) -> { demande[0] = u; Files.copy(source, c); });
        assertEquals(DistantHorizonsDernier.SECOURS.url(), demande[0]);
        assertEquals(List.of(), la(), "l'empreinte n'est pas la bonne : rien n'est posé, et aucun brouillon ne reste");
        assertTrue(DistantHorizonsDernier.SECOURS.sha512().matches("[0-9a-f]{128}"));
    }

    @Test
    void telechargementRate_ouVersionQueNotreJeuRefuse_lAncienneReste() throws Exception {
        Files.writeString(mods.resolve(VIEUX), "vieux");
        Version v = neuf();
        DistantHorizonsDernier.appliquer(mods, true, () -> v, (u, c) -> { Files.writeString(c, "coupé"); throw new IOException("réseau"); });
        assertEquals(List.of(VIEUX), la());
        DistantHorizonsDernier.appliquer(mods, true, () -> v, (u, c) -> Files.writeString(c, "abîmé"));
        assertEquals(List.of(VIEUX), la());
        for (String fiche : new String[]{"{\"depends\":{\"fabricloader\":\">=0.19.0\"}}", "{\"depends\":{\"minecraft\":\">=1.21.4\"}}", "{\"breaks\":{\"iris\":\"<1.9\"}}", "pas du json"}) {
            jar(source, fiche);
            Version w = neuf();
            DistantHorizonsDernier.appliquer(mods, true, () -> w, this::copie);
            assertEquals(List.of(VIEUX), la(), fiche);
        }
    }

    @Test
    void unJarPoseParLeJoueurResteQuandLeReglageEstCoupe() throws Exception {
        Files.writeString(mods.resolve("DistantHorizons-3.1.0-1.21.1-fabric.jar"), "le sien");
        DistantHorizonsDernier.appliquer(mods, false, () -> null, this::copie);
        assertEquals(List.of("DistantHorizons-3.1.0-1.21.1-fabric.jar"), la());
        Files.writeString(mods.resolve(VIEUX), "posé par un ancien launcher");
        DistantHorizonsDernier.appliquer(mods, false, () -> null, this::copie);
        assertEquals(List.of("DistantHorizons-3.1.0-1.21.1-fabric.jar"), la());
    }

    private static String version(String nom, String type, String date, String jeu, String chargeur, String url, String h) {
        return "{\"version_type\":\"" + type + "\",\"date_published\":\"" + date + "\",\"loaders\":[\"" + chargeur + "\"],\"game_versions\":[\"" + jeu + "\"],\"files\":[{\"filename\":\"" + nom
                + "\",\"primary\":true,\"url\":\"" + url + "\",\"hashes\":{\"sha512\":\"" + h + "\"}}]}";
    }

    @Test
    void laReponseDeModrinth() {
        String h = "a".repeat(128), u = "https://cdn.modrinth.com/data/uCdwusMi/x.jar";
        String tout = "[" + String.join(",", version("DistantHorizons-3.4.jar", "release", "2026-12-03T10:00:00Z", "1.21.1", "fabric", u, h),
                version("DistantHorizons-3.5.jar", "release", "2026-12-24T10:00:00Z", "1.21.1", "fabric", u, h),
                version("DistantHorizons-3.6-beta.jar", "beta", "2026-12-26T10:00:00Z", "1.21.1", "fabric", u, h),
                version("DistantHorizons-3.7.jar", "release", "2026-12-27T10:00:00Z", "1.21.4", "fabric", u, h),
                version("DistantHorizons-3.8.jar", "release", "2026-12-27T10:00:00Z", "1.21.1", "forge", u, h),
                version("DistantHorizons-3.9.jar", "release", "2026-12-27T10:00:00Z", "1.21.1", "fabric", "https://ailleurs.example/x.jar", h),
                version("../DistantHorizons-4.jar", "release", "2026-12-27T10:00:00Z", "1.21.1", "fabric", u, h)) + "]";
        assertEquals("DistantHorizons-3.5.jar", DistantHorizonsDernier.lire(tout).fichier());
        for (String x : new String[]{"", "{}", "[]", "[{}]", "<html>", "null"}) assertNull(DistantHorizonsDernier.lire(x), x);
    }

    @Test
    void lesReglesDeFabric() {
        assertTrue(regle("\">=0.18.4\"", "0.18.4"));
        assertFalse(regle("\">=0.18.5\"", "0.18.4"));
        assertTrue(regle("[\"1.21\",\"1.21.1\"]", "1.21.1"));
        assertFalse(regle("[\"1.21.3\",\"1.21.4\"]", "1.21.1"));
        assertTrue(regle("\">=1.21 <1.21.2\"", "1.21.1"));
        assertFalse(regle("\">=1.21 <1.21.1\"", "1.21.1"));
        assertFalse(regle("\"<=1.7.4\"", "1.8.8"));
        assertTrue(regle("\"*\"", "1.8.8"));
        assertTrue(DistantHorizonsDernier.accepte(null, "1"));
    }

    private static boolean regle(String json, String v) { return DistantHorizonsDernier.accepte(JsonParser.parseString(json), v); }
}
