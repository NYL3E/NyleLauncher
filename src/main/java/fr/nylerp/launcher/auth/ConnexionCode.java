package fr.nylerp.launcher.auth;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fr.litarvan.openauth.microsoft.AuthTokens;
import fr.litarvan.openauth.microsoft.MicrosoftAuthenticator;
import fr.nylerp.launcher.auth.ConnexionImpossible.Motif;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * La connexion par le navigateur habituel du joueur. Microsoft donne un code et une page où il est déjà écrit
 * ({@code microsoft.com/link?otc=…}) ; le joueur s'y connecte et accepte, le launcher demande toutes les cinq secondes si c'est fait.
 *
 * <p>Microsoft refuse ce chemin aux comptes qui se connectent sans mot de passe, par un code reçu par e-mail (c'est le réglage
 * des comptes récents) : il répond alors {@code invalid_grant}, « user interaction is required », et aucun réglage n'y change
 * rien. Ce refus est rendu à part ({@link Motif#COMPTE_SANS_CODE}) : ces comptes passent par la page ({@link FenetreNavigateur}).
 */
public final class ConnexionCode {

    private static final Logger LOG = LoggerFactory.getLogger(ConnexionCode.class);

    /** Le code à montrer, et la page où il est déjà écrit. */
    public record Code(String signes, String page) { }

    /** Un refus peut être passager, le temps que le joueur finisse sur la page : on n'y croit qu'au troisième de suite. */
    private static final int REFUS_MAX = 3;

    private final HttpClient http = HttpClient.newBuilder().cookieHandler(new CookieManager()).connectTimeout(Duration.ofSeconds(15)).build();
    private final URI demande, jeton;
    private final Function<AuthTokens, Account> suite;

    ConnexionCode(String base, Function<AuthTokens, Account> suite) {
        this.demande = URI.create(base + "/oauth20_connect.srf");
        this.jeton = URI.create(base + "/oauth20_token.srf");
        this.suite = suite;
    }

    /** {@code pret} reçoit le code dès que Microsoft l'a donné (hors du fil JavaFX). Annuler l'attente arrête tout. */
    public static CompletableFuture<Account> ouvrir(Consumer<Code> pret) {
        return new ConnexionCode("https://login.live.com", MicrosoftAuth::depuisJetons).lancer(pret);
    }

    CompletableFuture<Account> lancer(Consumer<Code> pret) {
        CompletableFuture<Account> compte = new CompletableFuture<>();
        Thread t = new Thread(() -> {
            try {
                AuthTokens jetons = attendre(pret, compte);
                if (jetons != null) compte.complete(suite.apply(jetons));
            } catch (Throwable e) {
                ConnexionImpossible c = ConnexionImpossible.de(e);
                LOG.info("Connexion par code : arrêtée, {} ({})", c.motif, c.getMessage());
                compte.completeExceptionally(c);
            }
        }, "nyle-connexion-code");
        t.setDaemon(true);
        t.start();
        return compte;
    }

    /** Les jetons ; {@code null} si l'attente est abandonnée. */
    private AuthTokens attendre(Consumer<Code> pret, CompletableFuture<Account> compte) throws Exception {
        Reponse r = poster(demande, Map.of("client_id", MicrosoftAuthenticator.XBOX_LIVE_CLIENT_ID,
                "scope", MicrosoftAuthenticator.XBOX_LIVE_SERVICE_SCOPE, "response_type", "device_code"));
        if (r.statut != 200) throw new ConnexionImpossible(Motif.ERREUR, r.erreur(demande));
        String signes = r.texte("user_code"), page = r.texte("verification_uri");
        int pause = r.nombre("interval", 5);
        long fin = System.nanoTime() + Duration.ofSeconds(r.nombre("expires_in", 900)).toNanos();
        LOG.info("Connexion par code : code reçu, valable {} s", r.nombre("expires_in", 900));       // jamais le code lui-même
        pret.accept(new Code(signes, page + (page.contains("?") ? "&" : "?") + "otc=" + signes));

        Map<String, String> question = Map.of("client_id", MicrosoftAuthenticator.XBOX_LIVE_CLIENT_ID,
                "grant_type", "urn:ietf:params:oauth:grant-type:device_code", "device_code", r.texte("device_code"));
        int refus = 0;
        while (!compte.isDone()) {
            Thread.sleep(pause * 1000L);
            if (System.nanoTime() > fin) throw new ConnexionImpossible(Motif.CODE_EXPIRE, "code expiré");
            try {
                r = poster(jeton, question);
            } catch (IOException reseau) {                       // coupure d'un instant : le code reste valable
                LOG.info("Connexion par code : Microsoft injoignable, on continue ({})", reseau.toString());
                continue;
            }
            if (r.statut == 200) return new AuthTokens(r.texte("access_token"), r.texte("refresh_token"));
            switch (r.texte("error")) {
                case "authorization_pending" -> refus = 0;
                case "slow_down" -> pause += 5;
                case "authorization_declined", "access_denied" -> throw new ConnexionImpossible(Motif.REFUSEE, "refusée par le joueur");
                case "expired_token", "code_expired" -> throw new ConnexionImpossible(Motif.CODE_EXPIRE, "code expiré");
                default -> {
                    LOG.info("Connexion par code : refus {} sur {} ({})", ++refus, REFUS_MAX, r.erreur(jeton));
                    if (refus >= REFUS_MAX) throw new ConnexionImpossible(
                            r.texte("error").equals("invalid_grant") ? Motif.COMPTE_SANS_CODE : Motif.ERREUR, r.erreur(jeton));
                }
            }
        }
        return null;
    }

    private Reponse poster(URI adresse, Map<String, String> champs) throws IOException, InterruptedException {
        String corps = champs.entrySet().stream()
                .map(c -> c.getKey() + "=" + URLEncoder.encode(c.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
        HttpResponse<String> r = http.send(HttpRequest.newBuilder(adresse).timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/x-www-form-urlencoded").header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(corps)).build(), HttpResponse.BodyHandlers.ofString());
        JsonObject o;
        try {
            o = JsonParser.parseString(r.body()).getAsJsonObject();
        } catch (RuntimeException pasDuJson) {                   // page d'erreur, portail d'un wifi public
            throw new IOException("réponse illisible (HTTP " + r.statusCode() + ") de " + adresse);
        }
        return new Reponse(r.statusCode(), o);
    }

    private record Reponse(int statut, JsonObject corps) {
        String texte(String cle) { return corps.has(cle) ? corps.get(cle).getAsString() : ""; }
        int nombre(String cle, int defaut) { return corps.has(cle) ? corps.get(cle).getAsInt() : defaut; }
        String erreur(URI adresse) { return "HTTP " + statut + " for URL: " + adresse + " " + texte("error") + " : " + texte("error_description"); }
    }
}
