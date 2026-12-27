package fr.nylerp.launcher.update;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.nylerp.launcher.util.Downloader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/**
 * Distant Horizons, toujours à la dernière version (owner, 27/12/2026 : « je veux que la version que tu fasses installer aux gens soit la dernière à jour. Et que ça
 * soit tout le temps la dernière à jour »). Une version figée vieillit, et le mod le dit au joueur sur tout un écran au lancement.
 *
 * <p>À chaque lancement, réglage allumé : une question à Modrinth, la dernière version stable pour notre jeu, téléchargée à côté, son empreinte vérifiée, puis mise
 * en place ; l'ancienne ne part qu'ensuite. Modrinth muet, téléchargement raté ou version que notre jeu ne sait pas charger : celle qui marche reste. Première
 * installation sans réponse : {@link #SECOURS}. Réglage coupé : on ne retire que ce que le launcher a posé, jamais un jar déposé par le joueur.
 */
final class DistantHorizonsDernier {

    private static final Logger LOG = LoggerFactory.getLogger(DistantHorizonsDernier.class);

    static final String JEU = "1.21.1", CHARGEUR = "0.18.4", IRIS = "1.8.8";
    private static final String QUESTION = "https://api.modrinth.com/v2/project/distanthorizons/version?loaders=%5B%22fabric%22%5D&game_versions=%5B%22" + JEU + "%22%5D";
    private static final String DEBUT = "DistantHorizons-";
    /** Dans mods/, invisible du jeu (il ne lit que les .jar) : le nom du jar que le launcher a posé. */
    static final String MARQUE = ".distant-horizons-du-launcher";
    /** Les versions figées posées par les launchers d'avant, sans marque. */
    private static final List<String> ANCIENS = List.of("DistantHorizons-2.4.5-b-1.21.1-fabric-neoforge.jar", "DistantHorizons-3.0.3-b-1.21.1-fabric-neoforge.jar");

    record Version(String fichier, String url, String sha512) {}

    /** La dernière stable le 27/12/2026 : ne sert qu'à une première installation, Modrinth muet. */
    static final Version SECOURS = new Version("DistantHorizons-3.5.0-1.21.1-fabric-neoforge.jar",
            "https://cdn.modrinth.com/data/uCdwusMi/versions/tEprc6zx/DistantHorizons-3.5.0-1.21.1-fabric-neoforge.jar",
            "0d939a77f8431c2c609617633b13c7fd9bc407c2a1c5fd73b8362e55c64705544e7bd2d0944f5c2069fce7cd081f7334f4e5a231cdc5cdaf156b7420e83e130b");

    interface Telechargement { void vers(String url, Path cible) throws IOException; }

    static void appliquer(Path mods, boolean voulu) {
        appliquer(mods, voulu, DistantHorizonsDernier::demander, (url, cible) -> Downloader.toFile(url, cible, null));
    }

    /** Cœur testable : la question et le téléchargement sont donnés. Ne lève jamais. */
    static void appliquer(Path mods, boolean voulu, Supplier<Version> question, Telechargement reseau) {
        try {
            if (!voulu) {
                retirer(mods);
                return;
            }
            List<Path> la = jars(mods);
            Version v = question.get();
            if (v == null) {
                if (!la.isEmpty()) return;
                v = SECOURS;
            }
            Path cible = mods.resolve(v.fichier);
            if (!Files.isRegularFile(cible) || !v.sha512.equalsIgnoreCase(OptionalMods.sha512Hex(cible))) {
                LOG.info("Distant Horizons : installation de {}", v.fichier);
                Files.createDirectories(mods);
                Path neuf = mods.resolve(v.fichier + ".nouveau");
                try {
                    reseau.vers(v.url, neuf);
                    if (!v.sha512.equalsIgnoreCase(OptionalMods.sha512Hex(neuf))) throw new IOException("empreinte différente");
                    String refus = refus(neuf);
                    if (refus != null) throw new IOException(refus);
                    Files.move(neuf, cible, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException e) {
                    Files.deleteIfExists(neuf);
                    LOG.warn("Distant Horizons {} non installé ({}), {}", v.fichier, e.getMessage(), la.isEmpty() ? "nouvel essai au prochain lancement" : "la version en place reste");
                    return;
                }
            }
            Files.writeString(mods.resolve(MARQUE), v.fichier);
            for (Path p : la) if (!p.getFileName().toString().equals(v.fichier)) Files.deleteIfExists(p);   // deux versions du même mod : le jeu n'en veut qu'une
        } catch (Exception e) {
            LOG.warn("Distant Horizons laissé tel quel : {}", e.toString());
        }
    }

    private static void retirer(Path mods) throws IOException {
        List<String> notres = new ArrayList<>(ANCIENS);
        Path marque = mods.resolve(MARQUE);
        if (Files.isRegularFile(marque)) notres.add(Files.readString(marque).trim());
        for (Path p : jars(mods)) if (notres.contains(p.getFileName().toString()) && Files.deleteIfExists(p)) LOG.info("Distant Horizons coupé, retiré : {}", p.getFileName());
        Files.deleteIfExists(marque);
    }

    private static List<Path> jars(Path mods) throws IOException {
        if (!Files.isDirectory(mods)) return List.of();
        try (var s = Files.list(mods)) {
            return s.filter(Files::isRegularFile).filter(p -> nom(p.getFileName().toString())).toList();
        }
    }

    private static boolean nom(String n) { return n.startsWith(DEBUT) && n.endsWith(".jar") && !n.contains("/") && !n.contains("\\"); }

    private static Version demander() {
        try {
            HttpResponse<String> r = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build().send(
                    HttpRequest.newBuilder(URI.create(QUESTION)).timeout(Duration.ofSeconds(8)).header("User-Agent", "minecraft-launcher").GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return r.statusCode() == 200 ? lire(r.body()) : null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            LOG.info("Distant Horizons : Modrinth ne répond pas ({})", e.toString());
            return null;
        }
    }

    /** La plus récente version stable de la réponse de Modrinth, pour notre jeu et Fabric ; {@code null} : aucune ne convient, ou réponse illisible. */
    static Version lire(String json) {
        Version mieux = null;
        String date = "";
        try {
            for (JsonElement x : JsonParser.parseString(json).getAsJsonArray()) {
                JsonObject v = x.getAsJsonObject();
                String d = v.get("date_published").getAsString();
                if (d.compareTo(date) <= 0 || !"release".equals(v.get("version_type").getAsString())) continue;
                if (!contient(v.getAsJsonArray("loaders"), "fabric") || !contient(v.getAsJsonArray("game_versions"), JEU)) continue;
                for (JsonElement y : v.getAsJsonArray("files")) {
                    JsonObject f = y.getAsJsonObject();
                    String n = f.get("filename").getAsString(), u = f.get("url").getAsString(), h = f.getAsJsonObject("hashes").get("sha512").getAsString();
                    if (!f.get("primary").getAsBoolean() || !nom(n) || !u.startsWith("https://cdn.modrinth.com/data/") || !h.matches("[0-9a-fA-F]{128}")) continue;
                    mieux = new Version(n, u, h);
                    date = d;
                }
            }
        } catch (RuntimeException e) {
            return null;
        }
        return mieux;
    }

    private static boolean contient(JsonArray liste, String x) {
        for (JsonElement n : liste) if (x.equals(n.getAsString())) return true;
        return false;
    }

    /** Pourquoi notre jeu ne chargerait pas cette version (il refuserait de démarrer) ; {@code null} : rien ne s'y oppose. */
    static String refus(Path jar) throws IOException {
        try (ZipFile z = new ZipFile(jar.toFile())) {
            var e = z.getEntry("fabric.mod.json");
            if (e == null) return "pas un mod Fabric";
            JsonObject m = JsonParser.parseString(new String(z.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject demande = m.has("depends") ? m.getAsJsonObject("depends") : new JsonObject(), casse = m.has("breaks") ? m.getAsJsonObject("breaks") : new JsonObject();
            if (!accepte(demande.get("fabricloader"), CHARGEUR)) return "demande un autre chargeur que " + CHARGEUR;
            if (!accepte(demande.get("minecraft"), JEU)) return "pas pour Minecraft " + JEU;
            if (casse.has("iris") && accepte(casse.get("iris"), IRIS)) return "ne va pas avec Iris " + IRIS;
            return null;
        } catch (RuntimeException e) {
            return "fiche du mod illisible";
        }
    }

    private static final Pattern REGLE = Pattern.compile("(>=|<=|>|<|=|~|\\^)?\\s*(\\d+(?:\\.\\d+)*)\\S*");

    /** La version suit-elle une de ces règles de Fabric (une liste : l'une ou l'autre ; dans une règle, les morceaux séparés par des espaces : tous) ? « * » : oui. */
    static boolean accepte(JsonElement regles, String version) {
        if (regles == null || regles.isJsonNull()) return true;
        if (regles.isJsonArray()) {
            for (JsonElement r : regles.getAsJsonArray()) if (accepte(r, version)) return true;
            return regles.getAsJsonArray().isEmpty();
        }
        for (String morceau : regles.getAsString().trim().split("\\s+(?=[<>=~^\\d*])")) {
            Matcher r = REGLE.matcher(morceau);
            if (!r.matches()) continue;
            int c = compare(version, r.group(2));
            boolean ok = switch (r.group(1) == null ? "=" : r.group(1)) {
                case ">=", "~", "^" -> c >= 0;
                case "<=" -> c <= 0;
                case ">" -> c > 0;
                case "<" -> c < 0;
                default -> c == 0;
            };
            if (!ok) return false;
        }
        return true;
    }

    private static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int c = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0, i < y.length ? Integer.parseInt(y[i]) : 0);
            if (c != 0) return c;
        }
        return 0;
    }

    private DistantHorizonsDernier() {}
}
