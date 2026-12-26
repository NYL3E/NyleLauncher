package fr.nylerp.launcher.auth;

import com.sun.net.httpserver.HttpServer;
import fr.litarvan.openauth.microsoft.AuthTokens;
import fr.nylerp.launcher.auth.ConnexionImpossible.Motif;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La connexion par code devant un faux Microsoft qui répond mot pour mot ce que le vrai a répondu le 26/12/2026 (demande, attente,
 * code expiré, relevés sans compte) et, pour le refus des comptes sans mot de passe, ce que rapportent les autres lanceurs.
 */
class ConnexionCodeTest {

    private static final String ATTENTE = """
            {"error":"authorization_pending","error_description":"The provided request has not yet been authorized by the user. The user must input their code.","correlation_id":"0"}""";
    private static final String REFUS = """
            {"error":"invalid_grant","error_description":"The user could not be authenticated or user interaction is required.","correlation_id":"0"}""";
    private static final String JETONS = """
            {"token_type":"bearer","expires_in":86400,"scope":"service::user.auth.xboxlive.com::MBI_SSL","access_token":"ACCES-FAUX","refresh_token":"SUITE-FAUSSE","user_id":"0"}""";

    private HttpServer serveur;
    private final List<String> reponses = Collections.synchronizedList(new ArrayList<>());
    private final List<String> questions = Collections.synchronizedList(new ArrayList<>());
    private final List<String> temoins = Collections.synchronizedList(new ArrayList<>());
    private volatile int dureeCode = 900;
    private final CompletableFuture<ConnexionCode.Code> code = new CompletableFuture<>();
    private final CompletableFuture<AuthTokens> recus = new CompletableFuture<>();

    @BeforeEach
    void ouvrir() throws IOException {
        serveur = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        serveur.createContext("/", e -> {
            String corps = new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int statut = 200;
            String rep;
            if (e.getRequestURI().getPath().equals("/oauth20_connect.srf")) {
                assertTrue(corps.contains("response_type=device_code") && corps.contains("client_id=000000004C12AE6F"), corps);
                e.getResponseHeaders().add("Set-Cookie", "uaid=temoin; path=/; HttpOnly");
                rep = "{\"user_code\":\"ABCD2345\",\"device_code\":\"SECRET.D-APPAREIL\",\"verification_uri\":\"https://www.microsoft.com/link\",\"interval\":1,\"expires_in\":" + dureeCode + "}";
            } else {
                questions.add(corps);
                temoins.add(String.valueOf(e.getRequestHeaders().getFirst("Cookie")));
                rep = reponses.size() > 1 ? reponses.remove(0) : reponses.get(0);
                if (rep.equals("COUPURE")) { e.close(); return; }
                statut = rep.contains("access_token") ? 200 : 400;
            }
            byte[] b = rep.getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(statut, b.length);
            e.getResponseBody().write(b);
            e.close();
        });
        serveur.start();
    }

    @AfterEach
    void fermer() { serveur.stop(0); }

    private CompletableFuture<Account> lancer(String... suite) {
        reponses.addAll(List.of(suite));
        return new ConnexionCode("http://127.0.0.1:" + serveur.getAddress().getPort(), jetons -> {
            recus.complete(jetons);
            return new Account(Account.Type.MICROSOFT, "Essai", "0", "acces-minecraft", jetons.getRefreshToken());
        }).lancer(code::complete);
    }

    private static Motif motif(CompletableFuture<Account> f) {
        ExecutionException e = assertThrows(ExecutionException.class, () -> f.get(15, TimeUnit.SECONDS));
        return ConnexionImpossible.de(e).motif;
    }

    @Test
    void laPageOuvertePorteDejaLeCode() throws Exception {
        CompletableFuture<Account> f = lancer(ATTENTE);
        ConnexionCode.Code c = code.get(5, TimeUnit.SECONDS);
        assertEquals("ABCD2345", c.signes());
        assertEquals("https://www.microsoft.com/link?otc=ABCD2345", c.page());
        f.cancel(true);
    }

    @Test
    void accepteeApresUneAttenteUneCoupureEtUnRefusPassager() throws Exception {
        Account a = lancer(ATTENTE, "COUPURE", REFUS, ATTENTE, REFUS, REFUS, JETONS).get(20, TimeUnit.SECONDS);
        assertEquals("SUITE-FAUSSE", a.refreshToken());
        assertEquals("ACCES-FAUX", recus.get().getAccessToken());
        assertTrue(questions.get(0).contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code"), questions.get(0));
        assertTrue(questions.get(0).contains("device_code=SECRET.D-APPAREIL"), questions.get(0));
        assertTrue(temoins.stream().allMatch(t -> t.contains("uaid=temoin")), "témoin renvoyé : " + temoins);
    }

    @Test
    void compteSansMotDePasse() {
        assertEquals(Motif.COMPTE_SANS_CODE, motif(lancer(ATTENTE, REFUS)));
        assertEquals(4, questions.size(), "on n'y croit qu'au troisième refus de suite");
    }

    @Test
    void refuseeParLeJoueur() {
        assertEquals(Motif.REFUSEE, motif(lancer("{\"error\":\"authorization_declined\"}")));
    }

    @Test
    void codeExpireDitParMicrosoft() {
        assertEquals(Motif.CODE_EXPIRE, motif(lancer("{\"error\":\"expired_token\"}")));
    }

    @Test
    void codeExpireSansQueMicrosoftLeDise() {
        dureeCode = 2;
        assertEquals(Motif.CODE_EXPIRE, motif(lancer(ATTENTE)));
    }

    @Test
    void erreurInconnueExpliqueeSansPerdreLeDetail() {
        CompletableFuture<Account> f = lancer("{\"error\":\"unauthorized_client\",\"error_description\":\"interdit\"}");
        assertEquals(Motif.ERREUR, motif(f));
        ConnexionImpossible e = ConnexionImpossible.de(assertThrows(ExecutionException.class, f::get));
        assertTrue(e.getMessage().contains("unauthorized_client"), e.getMessage());
        assertFalse(e.getMessage().contains("SECRET"), e.getMessage());
    }

    @Test
    void annuleeElleNeDemandePlusRien() throws Exception {
        CompletableFuture<Account> f = lancer(ATTENTE);
        code.get(5, TimeUnit.SECONDS);
        Thread.sleep(1300);
        assertTrue(f.cancel(true));
        int alors = questions.size();
        Thread.sleep(2300);
        assertTrue(questions.size() <= alors + 1, alors + " puis " + questions.size());
        assertNull(recus.getNow(null));
    }

    @Test
    void sansReseauCestLeReseauQuiEstDit() {
        CompletableFuture<Account> f = new ConnexionCode("http://127.0.0.1:1", j -> null).lancer(code::complete);
        assertEquals(Motif.ERREUR, motif(f));
        ConnexionImpossible e = ConnexionImpossible.de(assertThrows(ExecutionException.class, f::get));
        assertEquals("Pas de connexion à Microsoft", AuthErrorExplainer.explain(e.getMessage()).title(), e.getMessage());
    }
}
