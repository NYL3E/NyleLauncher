package fr.nylerp.launcher.auth;

import fr.litarvan.openauth.microsoft.AuthTokens;
import fr.litarvan.openauth.microsoft.MicrosoftAuthResult;
import fr.litarvan.openauth.microsoft.MicrosoftAuthenticationException;
import fr.litarvan.openauth.microsoft.MicrosoftAuthenticator;
import fr.litarvan.openauth.microsoft.model.response.MinecraftProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * Le compte Microsoft du joueur. Trois portes d'entrée : la page intégrée ({@link PageIntegree}), la même page dans une
 * fenêtre d'Edge ou de Chrome ({@link FenetreNavigateur}), un code dans le navigateur habituel ({@link ConnexionCode}).
 * Toutes trois se présentent à Microsoft sous le même identifiant d'application et rendent les mêmes jetons : la suite (Xbox
 * Live, Minecraft, profil) et le renouvellement sont donc communs, et un compte se renouvelle sans savoir par où il est entré.
 */
public final class MicrosoftAuth {

    private static final Logger LOG = LoggerFactory.getLogger(MicrosoftAuth.class);

    /** OpenAuth, dont la demande et la lecture de l'adresse de fin ne sont ouvertes qu'à ses héritiers. */
    private static final class Porte extends MicrosoftAuthenticator {
        String demande() {
            return MICROSOFT_AUTHORIZATION_ENDPOINT + "?" + getLoginParams().entrySet().stream()
                    .map(e -> e.getKey() + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                    .collect(Collectors.joining("&"));
        }
        AuthTokens jetons(String adresseDeFin) throws MicrosoftAuthenticationException { return extractTokens(adresseDeFin); }
    }

    /** La page de connexion de Microsoft. Elle finit sur {@code oauth20_desktop.srf}, les jetons dans l'adresse. */
    static String pageDeConnexion() { return new Porte().demande(); }

    /** Le compte, d'après l'adresse sur laquelle Microsoft a fini. */
    static Account depuisAdresse(String adresseDeFin) {
        try {
            return depuisJetons(new Porte().jetons(adresseDeFin));
        } catch (MicrosoftAuthenticationException e) {
            throw ConnexionImpossible.de(e);
        }
    }

    /** Xbox Live, puis Minecraft, puis le profil. */
    static Account depuisJetons(AuthTokens jetons) {
        try {
            Account a = compte(new Porte().loginWithTokens(jetons, true));
            LOG.info("Microsoft login OK — {} ({})", a.username(), a.uuid());
            return a;
        } catch (Exception e) {
            LOG.error("Microsoft login FAILED: {}", e.toString(), e);
            throw ConnexionImpossible.de(e);
        }
    }

    /**
     * La page de connexion dans le launcher. Annuler l'attente referme la fenêtre ; une page qui ne s'ouvre pas donne
     * {@link ConnexionImpossible.Motif#PAGE_EN_PANNE}.
     */
    public static CompletableFuture<Account> loginWithWebview() {
        LOG.info("Connexion Microsoft : page intégrée…");
        // Des cookies neufs à chaque essai, que la page lit au moment de s'ouvrir : sans cela Microsoft reprendrait le
        // compte précédent sans réafficher la page, et l'on ne pourrait plus en changer sans relancer le launcher. Tous sont
        // acceptés : la connexion passe par plusieurs domaines de Microsoft.
        CookieHandler.setDefault(new CookieManager(null, CookiePolicy.ACCEPT_ALL));
        CompletableFuture<Account> compte = new CompletableFuture<>();
        CompletableFuture<String> page = PageIntegree.ouvrir(pageDeConnexion());
        compte.whenComplete((a, e) -> page.cancel(true));       // sans effet quand la page a déjà répondu
        page.thenApplyAsync(MicrosoftAuth::depuisAdresse).whenComplete((a, e) -> {
            if (e == null) compte.complete(a);
            else compte.completeExceptionally(ConnexionImpossible.de(e));
        });
        return compte;
    }

    /** Silent re-auth from a saved refresh token. */
    public static CompletableFuture<Account> refresh(String refreshToken) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return compte(new MicrosoftAuthenticator().loginWithRefreshToken(refreshToken));
            } catch (Exception e) {
                throw new RuntimeException("Refresh MS échoué: " + e.getMessage(), e);
            }
        });
    }

    private static Account compte(MicrosoftAuthResult r) {
        MinecraftProfile profil = r.getProfile();
        return new Account(Account.Type.MICROSOFT, profil.getName(), formatUuid(profil.getId()), r.getAccessToken(), r.getRefreshToken());
    }

    private static String formatUuid(String raw) {
        // Minecraft profile ids come dashed-less; normalise to RFC 4122 form.
        if (raw.length() != 32) return raw;
        return raw.substring(0, 8) + "-" +
                raw.substring(8, 12) + "-" +
                raw.substring(12, 16) + "-" +
                raw.substring(16, 20) + "-" +
                raw.substring(20);
    }

    private MicrosoftAuth() {}
}
