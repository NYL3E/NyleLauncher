package fr.nylerp.launcher.skin;

import com.sun.net.httpserver.HttpServer;
import fr.nylerp.launcher.auth.Account;
import fr.nylerp.launcher.auth.OfflineAuth;
import fr.nylerp.launcher.config.ModeDeJeu;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Quel skin porte le compte connecté : l'ordre de la règle, le disque, les refus et les coupures. Faux serveur local, jamais Mojang. */
class SkinJoueurTest {

    private static final String ID = "11112222333344445555666677778888", ROUGE = "a1".repeat(32), VERT = "b2".repeat(32);
    private static final Account OFFICIEL = new Account(Account.Type.MICROSOFT, "Essai", "11112222-3333-4444-5555-666677778888", "x", null);
    private static final Account LIBRE = OfflineAuth.login("Essai_Libre");

    @TempDir Path dossier;
    private HttpServer faux;
    private int port;
    /** Chemin → octets à servir, ou un numéro d'erreur ; un chemin absent répond 404. */
    private final Map<String, Object> reponses = new ConcurrentHashMap<>();
    private final List<String> demandes = new CopyOnWriteArrayList<>();

    @BeforeEach void ouvrir() throws IOException {
        demarrer(0);
        port = faux.getAddress().getPort();
        reponses.put("/texture/" + ROUGE, png(0xFFCC0000));
        reponses.put("/texture/" + VERT, png(0xFF00CC00));
    }

    @AfterEach void fermer() { faux.stop(0); }

    private void demarrer(int p) throws IOException {
        faux = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), p), 0);
        faux.createContext("/", e -> {
            String chemin = e.getRequestURI().getPath();
            demandes.add(chemin);
            Object r = reponses.getOrDefault(chemin, 404);
            byte[] corps = r instanceof byte[] b ? b : new byte[0];
            e.sendResponseHeaders(r instanceof Integer n ? n : 200, corps.length == 0 ? -1 : corps.length);
            e.getResponseBody().write(corps);
            e.close();
        });
        faux.start();
    }

    private SkinJoueur service() { return service(40, 600_000); }

    private SkinJoueur service(long reprise, long partage) {
        String base = "http://127.0.0.1:" + port + "/";
        return new SkinJoueur(base + "pseudo/", base + "profil/", base + "texture/", dossier.resolve("skins"), dossier.resolve("skin-en-jeu.json"), reprise, partage);
    }

    private static byte[] png(int couleur) throws IOException {
        BufferedImage i = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++) i.setRGB(x, y, couleur);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(i, "png", o);
        return o.toByteArray();
    }

    private static byte[] profil(String adresse, boolean fins) {
        String textures = "{\"textures\":{\"SKIN\":{\"url\":\"" + adresse + "\"" + (fins ? ",\"metadata\":{\"model\":\"slim\"}" : "") + "}}}";
        return ("{\"id\":\"" + ID + "\",\"name\":\"Essai\",\"properties\":[{\"name\":\"textures\",\"value\":\""
                + Base64.getEncoder().encodeToString(textures.getBytes()) + "\"}]}").getBytes();
    }

    private static String mojang(String texture) { return "http://textures.minecraft.net/texture/" + texture; }

    private void enJeu(String uuid, String adresse, boolean fin) throws IOException {
        Files.writeString(dossier.resolve("skin-en-jeu.json"), "{\"uuid\":\"" + uuid + "\",\"url\":\"" + adresse + "\",\"fin\":" + fin + "}");
    }

    /** Ce que reçoit le personnage des mini-jeux, dans l'ordre ; vide : « inconnu ». */
    private static BlockingQueue<Optional<Skin>> suivre(SkinJoueur s, Account c) { return suivre(s, c, ModeDeJeu.MINIJEUX, true); }

    private static BlockingQueue<Optional<Skin>> suivre(SkinJoueur s, Account c, ModeDeJeu univers, boolean relire) {
        BlockingQueue<Optional<Skin>> recus = new LinkedBlockingQueue<>();
        s.suivre(c, univers, relire, skin -> recus.add(Optional.ofNullable(skin)));
        return recus;
    }

    private static Skin prochain(BlockingQueue<Optional<Skin>> recus) throws InterruptedException {
        Optional<Skin> s = recus.poll(5, TimeUnit.SECONDS);
        assertNotNull(s, "rien reçu");
        return s.orElseThrow(() -> new AssertionError("skin inconnu"));
    }

    private static void inconnu(BlockingQueue<Optional<Skin>> recus) throws InterruptedException {
        assertEquals(Optional.empty(), recus.poll(5, TimeUnit.SECONDS));
        plusRien(recus);
    }

    private static void plusRien(BlockingQueue<Optional<Skin>> recus) throws InterruptedException { assertNull(recus.poll(300, TimeUnit.MILLISECONDS), "un skin de trop"); }

    private static void couleur(int attendue, Skin s) { assertEquals(attendue, s.points()[9 * 64 + 9]); }

    // ── La règle ─────────────────────────────────────────────────────────────────────────────────

    @Test void unCompteOfficielPorteSonSkinEtLeRetrouveHorsLigne() throws Exception {
        reponses.put("/profil/" + ID, profil(mojang(ROUGE), true));
        BlockingQueue<Optional<Skin>> recus = suivre(service(), OFFICIEL);
        Skin s = prochain(recus);
        couleur(0xFFCC0000, s);
        assertTrue(s.brasFins());
        plusRien(recus);
        assertEquals(List.of("/profil/" + ID, "/texture/" + ROUGE), demandes, "deux demandes, jamais plus");

        faux.stop(0);
        assertEquals(s, prochain(suivre(service(), OFFICIEL)), "au lancement suivant, sans réseau : le même, tout de suite");
    }

    @Test void unAutreComptePorteLeSkinDuCompteOfficielDeSonPseudo() throws Exception {
        reponses.put("/pseudo/Essai_Libre", ("{\"id\":\"" + ID + "\",\"name\":\"Essai_Libre\"}").getBytes());
        reponses.put("/profil/" + ID, profil(mojang(VERT), false));
        Skin s = prochain(suivre(service(), LIBRE));
        couleur(0xFF00CC00, s);
        assertFalse(s.brasFins());
        assertEquals(List.of("/pseudo/Essai_Libre", "/profil/" + ID, "/texture/" + VERT), demandes);
    }

    @Test void unPseudoLibreDonneLeSkinDorigineDuJeu() throws Exception {
        assertEquals(Skin.origine(UUID.fromString(LIBRE.uuid())), prochain(suivre(service(), LIBRE)));
        assertEquals(List.of("/pseudo/Essai_Libre"), demandes);
    }

    @Test void unCompteOfficielSansSkinALeSkinDorigine() throws Exception {
        reponses.put("/profil/" + ID, ("{\"id\":\"" + ID + "\",\"properties\":[{\"name\":\"textures\",\"value\":\""
                + Base64.getEncoder().encodeToString("{\"textures\":{}}".getBytes()) + "\"}]}").getBytes());
        assertEquals(Skin.origine(UUID.fromString(OFFICIEL.uuid())), prochain(suivre(service(), OFFICIEL)));
    }

    // ── Le skin porté en jeu ─────────────────────────────────────────────────────────────────────

    @Test void leSkinPorteEnJeuPasseAvantEtSonRetraitRendLeSkinHabituel() throws Exception {
        reponses.put("/profil/" + ID, profil(mojang(ROUGE), false));
        SkinJoueur service = service();
        couleur(0xFFCC0000, prochain(suivre(service, OFFICIEL)));
        demandes.clear();

        enJeu(OFFICIEL.uuid(), "https://textures.minecraft.net/texture/" + VERT, true);
        BlockingQueue<Optional<Skin>> recus = suivre(service, OFFICIEL);                    // retour du jeu : la fenêtre se montre
        couleur(0xFFCC0000, prochain(recus));
        Skin choisi = prochain(recus);
        couleur(0xFF00CC00, choisi);
        assertTrue(choisi.brasFins());
        assertEquals(List.of("/texture/" + VERT), demandes, "l'annuaire n'est pas interrogé");

        Files.delete(dossier.resolve("skin-en-jeu.json"));
        recus = suivre(service, OFFICIEL);
        couleur(0xFFCC0000, prochain(recus));
        plusRien(recus);
        assertEquals(1, demandes.size(), "le skin du compte est déjà là");
    }

    @Test void horsDesMinijeuxUnCompteOfficielGardeLeSkinDeSonCompte() throws Exception {
        reponses.put("/profil/" + ID, profil(mojang(ROUGE), false));
        enJeu(OFFICIEL.uuid(), "https://textures.minecraft.net/texture/" + VERT, false);
        SkinJoueur service = service();
        for (int tour = 0; tour < 2; tour++) {
            couleur(0xFF00CC00, prochain(suivre(service, OFFICIEL)));
            for (ModeDeJeu ailleurs : new ModeDeJeu[]{ModeDeJeu.NYLERP, ModeDeJeu.POKENYLE}) {
                BlockingQueue<Optional<Skin>> recus = suivre(service, OFFICIEL, ailleurs, false);
                couleur(0xFFCC0000, prochain(recus));
                plusRien(recus);
            }
        }
        assertEquals(List.of("/texture/" + VERT, "/profil/" + ID, "/texture/" + ROUGE), demandes, "passer de l'un à l'autre ne redemande rien");

        faux.stop(0);
        service = service();
        couleur(0xFF00CC00, prochain(suivre(service, OFFICIEL)));
        couleur(0xFFCC0000, prochain(suivre(service, OFFICIEL, ModeDeJeu.NYLERP, false)));
    }

    @Test void unAutreCompteGardePartoutLeSkinChoisiEnJeu() throws Exception {
        enJeu(LIBRE.uuid(), "https://textures.minecraft.net/texture/" + VERT, false);
        SkinJoueur service = service();
        for (ModeDeJeu m : ModeDeJeu.values()) couleur(0xFF00CC00, prochain(suivre(service, LIBRE, m, m == ModeDeJeu.MINIJEUX)));
        assertEquals(List.of("/texture/" + VERT), demandes);
    }

    @Test void unPseudoLibreQuiRetireSonSkinReprendLeSkinDorigine() throws Exception {
        enJeu(LIBRE.uuid(), "https://textures.minecraft.net/texture/" + VERT, false);
        SkinJoueur service = service();
        couleur(0xFF00CC00, prochain(suivre(service, LIBRE)));
        Files.delete(dossier.resolve("skin-en-jeu.json"));
        assertEquals(Skin.origine(UUID.fromString(LIBRE.uuid())), prochain(suivre(service, LIBRE)));
    }

    @Test void uneNoteQuiNestPasALuiOuPasDeMojangEstIgnoree() throws Exception {
        reponses.put("/profil/" + ID, profil(mojang(ROUGE), false));
        String bonne = "https://textures.minecraft.net/texture/" + VERT;
        for (String[] note : new String[][]{{UUID.randomUUID().toString(), bonne}, {OFFICIEL.uuid(), "http://textures.minecraft.net/texture/" + VERT},
                {OFFICIEL.uuid(), "https://ailleurs.example/texture/" + VERT}, {OFFICIEL.uuid(), bonne + "?x=1"}, {OFFICIEL.uuid(), "file:///etc/hosts"}}) {
            enJeu(note[0], note[1], false);
            Files.deleteIfExists(dossier.resolve("skins").resolve(OFFICIEL.uuid() + ".json"));
            couleur(0xFFCC0000, prochain(suivre(service(), OFFICIEL)));
        }
        for (String abime : new String[]{"", "{", "[]", "null", "{\"uuid\":3}", "{\"uuid\":\"" + OFFICIEL.uuid() + "\"}"}) {
            Files.writeString(dossier.resolve("skin-en-jeu.json"), abime);
            Files.deleteIfExists(dossier.resolve("skins").resolve(OFFICIEL.uuid() + ".json"));
            couleur(0xFFCC0000, prochain(suivre(service(), OFFICIEL)));
        }
        assertFalse(demandes.contains("/texture/" + VERT));
    }

    // ── Le disque, les refus, les coupures ───────────────────────────────────────────────────────

    @Test void unRefusNeffaceRienEtNeSeRepetePas() throws Exception {
        reponses.put("/profil/" + ID, 429);
        inconnu(suivre(service(), OFFICIEL));
        assertEquals(1, demandes.size(), "une seule demande, même refusée");

        reponses.put("/profil/" + ID, profil(mojang(ROUGE), false));
        couleur(0xFFCC0000, prochain(suivre(service(), OFFICIEL)));
        String fiche = Files.readString(dossier.resolve("skins").resolve(OFFICIEL.uuid() + ".json"));
        for (int refus : new int[]{429, 500, 503, 404, 204}) {
            reponses.put("/profil/" + ID, refus);
            BlockingQueue<Optional<Skin>> recus = suivre(service(), OFFICIEL);
            couleur(0xFFCC0000, prochain(recus));
            plusRien(recus);
        }
        assertEquals(fiche, Files.readString(dossier.resolve("skins").resolve(OFFICIEL.uuid() + ".json")));
    }

    @Test void unPseudoDevenuInconnuGardeLeSkinDejaTrouve() throws Exception {
        reponses.put("/pseudo/Essai_Libre", ("{\"id\":\"" + ID + "\"}").getBytes());
        reponses.put("/profil/" + ID, profil(mojang(VERT), false));
        couleur(0xFF00CC00, prochain(suivre(service(), LIBRE)));
        reponses.remove("/pseudo/Essai_Libre");
        BlockingQueue<Optional<Skin>> recus = suivre(service(), LIBRE);
        couleur(0xFF00CC00, prochain(recus));
        plusRien(recus);
    }

    @Test void reseauCoupeAuPremierLancementPuisRevenu() throws Exception {
        faux.stop(0);
        reponses.put("/profil/" + ID, profil(mojang(ROUGE), false));
        SkinJoueur service = service(1000, 600_000);
        BlockingQueue<Optional<Skin>> recus = suivre(service, OFFICIEL);
        inconnu(recus);                                                           // le guerrier bleu ; la recherche continue
        demarrer(port);
        couleur(0xFFCC0000, prochain(recus));
        couleur(0xFFCC0000, prochain(suivre(service, OFFICIEL)));
        assertEquals(List.of("/profil/" + ID, "/texture/" + ROUGE), demandes);
    }

    @Test void unSkinChangeRemplaceLeDernierConnu() throws Exception {
        reponses.put("/profil/" + ID, profil(mojang(ROUGE), false));
        prochain(suivre(service(), OFFICIEL));
        reponses.put("/profil/" + ID, profil(mojang(VERT), false));
        BlockingQueue<Optional<Skin>> recus = suivre(service(), OFFICIEL);
        couleur(0xFFCC0000, prochain(recus));
        couleur(0xFF00CC00, prochain(recus));
        plusRien(recus);
    }

    @Test void leMemeSkinNestNiReprisNiRetelecharge() throws Exception {
        reponses.put("/profil/" + ID, profil(mojang(ROUGE), false));
        prochain(suivre(service(), OFFICIEL));
        demandes.clear();
        BlockingQueue<Optional<Skin>> recus = suivre(service(), OFFICIEL);
        prochain(recus);
        plusRien(recus);
        assertEquals(List.of("/profil/" + ID), demandes, "l'image est déjà là");
    }

    @Test void laCarteLaSceneEtLesRetoursPartagentUneSeuleRecherche() throws Exception {
        reponses.put("/profil/" + ID, profil(mojang(ROUGE), false));
        SkinJoueur service = service();
        BlockingQueue<Optional<Skin>> carte = suivre(service, OFFICIEL), scene = suivre(service, OFFICIEL);
        couleur(0xFFCC0000, prochain(carte));
        couleur(0xFFCC0000, prochain(scene));
        for (int i = 0; i < 5; i++) prochain(suivre(service, OFFICIEL));
        assertEquals(List.of("/profil/" + ID, "/texture/" + ROUGE), demandes);
    }

    @Test void seulLePersonnageRefaitUneRechercheAncienne() throws Exception {
        reponses.put("/profil/" + ID, profil(mojang(ROUGE), false));
        SkinJoueur service = service(40, 0);                                      // toute recherche est aussitôt trop ancienne
        plusRien(tout(suivre(service, OFFICIEL)));
        demandes.clear();
        for (int i = 0; i < 5; i++) for (ModeDeJeu m : ModeDeJeu.values()) couleur(0xFFCC0000, prochain(suivre(service, OFFICIEL, m, false)));
        assertEquals(List.of(), demandes, "rouvrir le menu des comptes ou changer d'univers ne redemande rien");
        plusRien(tout(suivre(service, OFFICIEL)));
        assertEquals(List.of("/profil/" + ID), demandes, "le personnage, lui, relit");
    }

    private static BlockingQueue<Optional<Skin>> tout(BlockingQueue<Optional<Skin>> recus) throws InterruptedException {
        couleur(0xFFCC0000, prochain(recus));
        return recus;
    }

    @Test void uneImageOuUneAdresseDouteuseNEntrePas() throws Exception {
        reponses.put("/profil/" + ID, profil(mojang(ROUGE), false));
        for (byte[] corps : new byte[][]{"<html></html>".getBytes(), new byte[250_000]}) {
            reponses.put("/texture/" + ROUGE, corps);
            inconnu(suivre(service(), OFFICIEL));
        }
        reponses.put("/profil/" + ID, profil("http://ailleurs.example/texture/" + ROUGE, false));
        inconnu(suivre(service(), OFFICIEL));
        reponses.put("/profil/" + ID, "pas du json".getBytes());
        inconnu(suivre(service(), OFFICIEL));
        assertFalse(Files.exists(dossier.resolve("skins")), "rien n'est gardé");
    }
}
