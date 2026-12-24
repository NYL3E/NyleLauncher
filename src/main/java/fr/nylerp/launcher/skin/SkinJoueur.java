package fr.nylerp.launcher.skin;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import fr.nylerp.launcher.auth.Account;
import fr.nylerp.launcher.config.AppPaths;
import fr.nylerp.launcher.config.ModeDeJeu;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LE SKIN DU COMPTE CONNECTÉ — le même qu'en jeu. Dans l'ordre :
 * <ol>
 *   <li>celui que le joueur portait dans les mini-jeux, que notre mod note dans {@code skin-en-jeu.json} (un {@code /skin} n'est connu
 *       que du serveur) ; hors des mini-jeux, un compte officiel garde le skin de son compte ;</li>
 *   <li>compte officiel : son skin ; autre compte : celui du compte officiel qui porte ce pseudo (la règle du serveur) ;</li>
 *   <li>sinon, le skin d'origine que le jeu donne à ce joueur.</li>
 * </ol>
 * Services officiels de Mojang seulement. Le dernier skin connu est gardé sur le disque : il s'affiche tout de suite et hors
 * ligne. Une seule recherche par ouverture de la fenêtre et par changement de compte, que se partagent le personnage, la carte et les
 * têtes de l'en-tête ; un refus ou une panne n'efface jamais rien.
 */
public final class SkinJoueur {

    private static final Logger LOG = LoggerFactory.getLogger(SkinJoueur.class);
    private static final Pattern TEXTURE = Pattern.compile("https?://textures\\.minecraft\\.net/texture/([0-9a-f]{20,80})");
    private static final int POIDS_MAX = 200_000;
    /** Passé ce délai sans rien savoir, on le dit ; assez pour qu'une connexion ordinaire réponde avant. */
    private static final int ATTENTE_MS = 1500;
    /** Réseau coupé : six autres essais, de plus en plus espacés (5 s, 10 s… 160 s). Une réponse, même un refus, arrête tout. */
    private static final int REPRISES = 6;
    private static final Gson GSON = new Gson();

    private static final class Officiel {
        /** Banc d'essai : {@code -Dnyle.skins=http://127.0.0.1:…/} remplace les trois services de Mojang. */
        static final String BANC = System.getProperty("nyle.skins");
        static final SkinJoueur SERVICE = new SkinJoueur(
                BANC != null ? BANC + "pseudo/" : "https://api.mojang.com/users/profiles/minecraft/",
                BANC != null ? BANC + "profil/" : "https://sessionserver.mojang.com/session/minecraft/profile/",
                BANC != null ? BANC + "texture/" : "https://textures.minecraft.net/texture/",
                AppPaths.launcherState().resolve("skins"), AppPaths.rootDir().resolve(ModeDeJeu.MINIJEUX.dossier).resolve("skin-en-jeu.json"), 5000, 600_000);
    }
    private static final class Reseau {
        static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    }

    /** Ce qui est écrit sur le disque. {@code texture} vide : le skin d'origine. {@code porte} : il vient de {@code skin-en-jeu.json}. */
    private record Fiche(String texture, boolean fins, String png, boolean porte) { }
    private record Connu(Fiche fiche, Skin skin) { }
    private record EnJeu(String uuid, String url, boolean fin) { }
    private record Recherche(long debut, EnJeu enJeu, Connu connu, CompletableFuture<Connu> reponse) { }
    /** Pas de réponse du tout : le réseau est coupé, ou le service ne répond pas. */
    private static final class Coupure extends IOException { Coupure(Throwable e) { super(e); } }

    private static final Fiche ORIGINE = new Fiche("", false, "", false);

    private final String pseudos, profils, textures;
    private final Path dossier, enJeu;
    private final long reprise, partage;
    /** Par nom de fiche : un compte officiel peut en avoir deux, son skin et celui qu'il porte dans les mini-jeux. */
    private final Map<String, Recherche> recherches = new HashMap<>();
    private final ExecutorService fils = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "skin-joueur");
        t.setDaemon(true);
        return t;
    });

    /**
     * @param reprise attente avant le premier nouvel essai quand le réseau est coupé, en millisecondes ; elle double à chaque fois
     * @param partage passé ce temps, en millisecondes, une recherche peut être refaite : le launcher reste parfois ouvert des jours
     */
    SkinJoueur(String pseudos, String profils, String textures, Path dossier, Path enJeu, long reprise, long partage) {
        this.pseudos = pseudos;
        this.profils = profils;
        this.textures = textures;
        this.dossier = dossier;
        this.enJeu = enJeu;
        this.reprise = reprise;
        this.partage = partage;
    }

    public static SkinJoueur officiel() { return Officiel.SERVICE; }

    /**
     * Donne le skin de ce compte, hors du fil d'affichage : le dernier connu tout de suite, puis celui de la recherche s'il est
     * différent. {@code null} : on n'en sait encore rien (réseau coupé, refus) ; la recherche peut toujours aboutir ensuite.
     *
     * @param univers celui où ce skin se montre
     * @param relire  refaire la recherche si elle a plus de dix minutes ; sinon une seule par compte, tant que le launcher est ouvert
     */
    public void suivre(Account compte, ModeDeJeu univers, boolean relire, Consumer<Skin> quand) {
        fils.execute(() -> {
            Recherche r = recherche(compte, univers, relire);
            CompletableFuture<Connu> premier = r.connu != null ? CompletableFuture.completedFuture(r.connu)
                    : r.reponse.copy().completeOnTimeout(null, ATTENTE_MS, TimeUnit.MILLISECONDS);
            premier.thenAccept(p -> {
                quand.accept(p == null ? null : p.skin);
                r.reponse.thenAccept(dernier -> {                                           // toujours après le premier
                    if (dernier != null && (p == null || !dernier.skin.equals(p.skin))) quand.accept(dernier.skin);
                });
            });
        });
    }

    private synchronized Recherche recherche(Account compte, ModeDeJeu univers, boolean relire) {
        EnJeu porte = univers == ModeDeJeu.MINIJEUX || compte.isOffline() ? porteEnJeu(compte) : null;
        String nom = compte.uuid() + (porte == null ? "" : "-jeu");
        Recherche avant = recherches.get(nom);
        boolean perimee = avant != null && relire && System.nanoTime() - avant.debut > partage * 1_000_000;
        if (avant != null && !perimee && Objects.equals(porte, avant.enJeu)) return avant;
        Connu connu = avant != null ? avant.reponse.getNow(avant.connu) : lire(compte, nom);
        if (connu == null && porte != null) connu = lire(compte, compte.uuid());                // skin tout juste choisi : celui du compte en attendant
        Connu dernier = connu;
        Recherche r = new Recherche(System.nanoTime(), porte, dernier, CompletableFuture.supplyAsync(() -> chercher(compte, nom, porte, dernier), fils));
        recherches.put(nom, r);
        return r;
    }

    /** Le skin trouvé, ou le dernier connu (peut-être aucun) si rien n'a pu répondre. */
    private Connu chercher(Account compte, String nom, EnJeu porte, Connu connu) {
        try {
            for (int essai = 0; ; essai++) {
                try {
                    Fiche neuve = demander(compte, porte, connu == null ? null : connu.fiche);
                    if (connu != null && neuve.equals(connu.fiche)) return connu;
                    Connu c = new Connu(neuve, skin(neuve, compte));
                    ecrire(nom, neuve);
                    return c;
                } catch (Coupure e) {
                    if (essai == REPRISES) throw e;
                    if (essai == 0) LOG.info("Skin de {} : pas de réponse ({}), nouvel essai plus tard", compte.username(), e.getMessage());
                    Thread.sleep(reprise << essai);
                }
            }
        } catch (IOException | RuntimeException | InterruptedException e) {
            LOG.info("Skin de {} laissé tel quel : {}", compte.username(), e.toString());
            return connu;
        }
    }

    // ── La règle ─────────────────────────────────────────────────────────────────────────────────

    private Fiche demander(Account compte, EnJeu porte, Fiche connue) throws IOException, InterruptedException {
        if (porte != null) return fiche(porte.url, porte.fin, connue, true);
        String id = compte.isOffline() ? identifiant(compte.username()) : compte.uuid().replace("-", "");
        if (id == null) return connue != null && !connue.porte ? connue : ORIGINE;           // pseudo libre : n'efface pas un skin déjà trouvé
        HttpResponse<byte[]> r = lire(profils + id);
        if (r.statusCode() != 200) throw new IOException("profil : " + r.statusCode());
        for (JsonElement e : objet(r.body()).getAsJsonArray("properties")) {
            JsonObject p = e.getAsJsonObject();
            if (!"textures".equals(p.get("name").getAsString())) continue;
            JsonObject skin = objet(Base64.getDecoder().decode(p.get("value").getAsString())).getAsJsonObject("textures").getAsJsonObject("SKIN");
            if (skin == null) break;
            JsonObject modele = skin.getAsJsonObject("metadata");
            return fiche(skin.get("url").getAsString(), modele != null && "slim".equals(modele.get("model").getAsString()), connue, false);
        }
        return ORIGINE;                                                                      // ce compte officiel n'a pas de skin à lui
    }

    /** L'identifiant du compte officiel qui porte ce pseudo, ou {@code null} si personne ne le porte. */
    private String identifiant(String pseudo) throws IOException, InterruptedException {
        HttpResponse<byte[]> r = lire(pseudos + URLEncoder.encode(pseudo, StandardCharsets.UTF_8));
        if (r.statusCode() == 404 || r.statusCode() == 204) return null;
        if (r.statusCode() != 200) throw new IOException("pseudo : " + r.statusCode());
        return objet(r.body()).get("id").getAsString();
    }

    /** Ce que notre mod a noté en jeu pour ce compte : seulement une texture de Minecraft. */
    private EnJeu porteEnJeu(Account compte) {
        try {
            if (!Files.isRegularFile(enJeu) || Files.size(enJeu) > POIDS_MAX) return null;
            EnJeu e = GSON.fromJson(Files.readString(enJeu), EnJeu.class);
            boolean aLui = e != null && e.uuid != null && e.uuid.replace("-", "").equalsIgnoreCase(compte.uuid().replace("-", ""));
            return aLui && e.url != null && e.url.startsWith("https:") && TEXTURE.matcher(e.url).matches() ? e : null;
        } catch (IOException | JsonParseException e) {
            return null;
        }
    }

    /** La fiche de cette texture ; l'image n'est téléchargée que si ce n'est pas celle qu'on a déjà. */
    private Fiche fiche(String url, boolean fins, Fiche connue, boolean porte) throws IOException, InterruptedException {
        Matcher m = TEXTURE.matcher(url);
        if (!m.matches()) throw new IOException("adresse de skin refusée");
        String texture = m.group(1);
        if (connue != null && connue.texture.equals(texture)) return new Fiche(texture, fins, connue.png, porte);
        HttpResponse<byte[]> r = lire(textures + texture);
        if (r.statusCode() != 200 || r.body().length > POIDS_MAX) throw new IOException("image : " + r.statusCode() + ", " + r.body().length + " octets");
        return new Fiche(texture, fins, Base64.getEncoder().encodeToString(r.body()), porte);
    }

    private static HttpResponse<byte[]> lire(String adresse) throws Coupure, InterruptedException {
        var reponse = Reseau.HTTP.sendAsync(HttpRequest.newBuilder(URI.create(adresse)).header("User-Agent", "NyleLauncher").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        try {
            return reponse.get(8, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            reponse.cancel(true);
            throw new Coupure(e.getCause() == null ? e : e.getCause());
        }
    }

    private static JsonObject objet(byte[] json) { return GSON.fromJson(new String(json, StandardCharsets.UTF_8), JsonObject.class); }

    // ── Le disque ────────────────────────────────────────────────────────────────────────────────

    private static Skin skin(Fiche f, Account compte) throws IOException {
        return f.texture.isEmpty() ? Skin.origine(UUID.fromString(compte.uuid())) : Skin.lire(Base64.getDecoder().decode(f.png), f.fins);
    }

    private Connu lire(Account compte, String nom) {
        try {
            Path p = dossier.resolve(nom + ".json");
            if (!Files.isRegularFile(p)) return null;
            Fiche f = GSON.fromJson(Files.readString(p), Fiche.class);
            return f == null || f.texture == null || f.png == null ? null : new Connu(f, skin(f, compte));
        } catch (IOException | RuntimeException e) {
            LOG.info("Skin gardé illisible pour {} : {}", compte.username(), e.toString());
            return null;
        }
    }

    /** Écrit d'un coup : jamais de fiche à moitié. */
    private void ecrire(String nom, Fiche f) {
        try {
            Files.createDirectories(dossier);
            Path tmp = Files.createTempFile(dossier, "skin", ".tmp");
            Files.writeString(tmp, GSON.toJson(f));
            Files.move(tmp, dossier.resolve(nom + ".json"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            LOG.info("Skin {} non gardé : {}", nom, e.toString());
        }
    }
}
