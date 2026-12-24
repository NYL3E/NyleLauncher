package fr.nylerp.launcher.ui.coquille;

import com.sun.net.httpserver.HttpServer;
import fr.nylerp.launcher.LauncherApp;
import fr.nylerp.launcher.auth.AccountStore;
import fr.nylerp.launcher.config.AppPaths;
import fr.nylerp.launcher.config.Settings;
import fr.nylerp.launcher.fond.Fond;
import fr.nylerp.launcher.ui.kit.BoutonCompte;
import fr.nylerp.launcher.ui.univers.PersonnageJoueur;
import javafx.animation.AnimationTimer;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.SnapshotParameters;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.paint.Color;
import javafx.scene.transform.Transform;
import javafx.stage.Popup;
import javafx.stage.Stage;
import javafx.stage.Window;

import javax.imageio.ImageIO;
import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * Essai du personnage aux couleurs du joueur : la VRAIE application, dans un dossier personnel isolé ({@code -Duser.home}) où les
 * comptes d'essai sont déjà posés. Ne JAMAIS le lancer sans ce dossier isolé. Captures 2x dans {@code essai.sortie}.
 *
 * <p>{@code essai.scenario} :
 * <ul>
 *   <li>{@code comptes} (d'origine) : l'univers Mini-jeux avec le premier compte, le passage aux suivants (le fondu image par image),
 *       puis l'écran de choix avec chacun ;</li>
 *   <li>{@code coupure} : premier lancement, réseau coupé ; il ne revient qu'après la première capture ;</li>
 *   <li>{@code enjeu} : une partie où le joueur change de skin, puis une autre où il le retire ;</li>
 *   <li>{@code entete} : la tête de l'en-tête dans les trois univers, au menu des comptes ouvert deux fois, avec chaque compte, puis
 *       après un skin choisi en jeu.</li>
 * </ul>
 * {@code essai.temoins=DOSSIER} : des têtes de 8 × 8 ({@code Steve.png}…) ; chaque tête que l'en-tête montre est notée sous le nom de
 * celle qui lui est identique. {@code essai.service=IMAGE} : la même tête rendue par un service d'images, pour comparer les deux boutons.
 * {@code essai.faux=DOSSIER} : un faux serveur de Mojang ({@code -Dnyle.skins=http://127.0.0.1:PORT/}) sert les fichiers
 * {@code pseudo/…}, {@code profil/…}, {@code texture/…} de ce dossier, et rien d'autre (404).
 */
public final class EssaiSkin extends LauncherApp {

    /** Point d'entrée : le lanceur java refuse une classe principale JavaFX hors modules. */
    public static final class Lancer {
        public static void main(String[] args) {
            sortie = new File(System.getProperty("essai.sortie", "essai-skin"));
            sortie.mkdirs();
            if (Fond.prendreLaMain(args)) Application.launch(EssaiSkin.class, args);
        }
    }

    private static final String SCENARIO = System.getProperty("essai.scenario", "comptes"), FAUX = System.getProperty("essai.faux");
    private static File sortie;
    private Stage stage;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        if (FAUX != null && !SCENARIO.equals("coupure")) ouvrirFauxServeur();
        super.start(stage);
        surveillerLaTete();
        Thread t = new Thread(this::scenario, "essai-skin");
        t.setDaemon(true);
        t.start();
    }

    private void scenario() {
        int code = 1;
        try {
            journal("la scène s'ouvre avec " + premiereApparence());
            dormir(Long.getLong("essai.attente", 6000));
            capturer("1-scene-" + compte());
            capturer("1-fond-" + compte(), fond());
            switch (SCENARIO) {
                case "coupure" -> retourDuReseau();
                case "enjeu" -> changerEnJeu();
                case "entete" -> comparerLesTetes();
                default -> changerDeCompte();
            }
            code = 0;
        } catch (Throwable e) {
            e.printStackTrace();
        }
        journal("FIN");
        System.exit(code);
    }

    private void changerDeCompte() {
        int scene = scene();
        for (int n = 1; n < AccountStore.list().size(); n++) {
            passerA(n);
            if (n == 1) filmer();
            dormir(2500);
            journal("fond animé après le changement de compte : " + (bouge() ? "oui" : "non"));
            capturer("3-scene-" + compte());
        }
        journal(scene != 0 && scene == scene() ? "la scène n'a pas été rechargée" : "ÉCHEC : la scène a été rechargée");
        for (int n = 0; n < AccountStore.list().size(); n++) {
            fx(() -> Settings.get().universVu = "");
            passerA(n);
            dormir(3500);
            capturer("4-choix-" + compte());
        }
    }

    /** Réseau coupé au premier lancement : le guerrier bleu, puis le skin du joueur en fondu dès qu'une réponse arrive. */
    private void retourDuReseau() {
        ouvrirFauxServeur();
        journal("le réseau est revenu");
        long debut = System.nanoTime();
        for (int i = 1; i <= 24; i++) { dormir(400); capturer(String.format("2-retour-%02d", i)); }
        journal("fin des captures après " + (System.nanoTime() - debut) / 1_000_000 + " ms");
        capturer("3-scene-" + compte());
        fx(() -> Settings.get().universVu = "");
        passerA(0);
        dormir(3000);
        capturer("4-choix-" + compte());
    }

    /** Deux parties factices, suivies par le launcher comme de vraies : {@code skin-en-jeu.json} apparaît pendant l'une, disparaît pendant l'autre. */
    private void changerEnJeu() throws IOException, InterruptedException {
        Path note = AppPaths.gameDir().resolve("skin-en-jeu.json");
        partie(() -> Files.writeString(note, System.getProperty("essai.enjeu")));
        capturer("2-apres-skin-choisi");
        partie(() -> Files.delete(note));
        capturer("3-apres-skin-retire");
    }

    // ── La tête de l'en-tête ─────────────────────────────────────────────────────────────────────

    private void comparerLesTetes() throws IOException, InterruptedException {
        for (String univers : new String[]{"nylerp", "pokenyle", "minijeux"}) aller(univers);
        fx(() -> bouton().setImage(new Image(new File(System.getProperty("essai.service")).toURI().toString(), 64, 64, true, false)));
        capturer("2-bouton-service", bouton());
        for (int i = 1; i <= 2; i++) {
            journal("le menu des comptes s'ouvre, fois n° " + i);
            fx(() -> bouton().fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, false, false, false, false)));
            Popup menu = (Popup) Window.getWindows().stream().filter(w -> w instanceof Popup).findFirst().orElseThrow();
            capturer("3-menu-" + i + "-ouverture", menu.getScene().getRoot());
            dormir(1500);
            capturer("3-menu-" + i, menu.getScene().getRoot());
            List<String> tetes = new ArrayList<>();
            fx(() -> { images(menu.getScene().getRoot(), tetes); menu.hide(); });
            journal("têtes du menu : " + tetes);
        }
        for (int n = AccountStore.list().size() - 1; n >= 0; n--) {
            journal("compte n° " + n + " : " + AccountStore.list().get(n).username() + ", " + AccountStore.list().get(n).type());
            passerA(n);
            dormir(2500);
            capturer("4-compte-" + n);
        }
        Path note = AppPaths.gameDir().resolve("skin-en-jeu.json");
        partie(() -> Files.writeString(note, System.getProperty("essai.enjeu")));
        for (String univers : new String[]{"minijeux", "nylerp", "pokenyle", "minijeux"}) aller(univers);
        partie(() -> Files.delete(note));
    }

    private void aller(String univers) {
        journal("univers " + univers);
        fx(() -> coquille().naviguer(univers));
        dormir(1200);
        capturer("2-bouton-" + univers, bouton());
        capturer("2-fenetre-" + univers);
    }

    private BoutonCompte bouton() { return (BoutonCompte) chercher(stage.getScene().getRoot(), n -> n instanceof BoutonCompte); }

    /** Tout ce que l'en-tête montre, image après image : le journal dit chaque changement. */
    private void surveillerLaTete() {
        new AnimationTimer() {
            private String avant = "";
            private long depuis;

            @Override public void handle(long instant) {
                BoutonCompte bouton = bouton();
                if (bouton == null) return;
                List<String> vue = new ArrayList<>();
                images(bouton, vue);
                String tete = vue.isEmpty() ? "la silhouette" : vue.get(0);
                if (tete.equals(avant)) return;
                journal("l'en-tête montre " + tete + (avant.isEmpty() ? "" : ", après " + avant + " pendant " + (instant - depuis) / 1_000_000 + " ms"));
                avant = tete;
                depuis = instant;
            }
        }.start();
    }

    private static void images(Node n, List<String> noms) {
        if (n instanceof ImageView v) noms.add(nom(v.getImage()));
        if (n instanceof Parent p) p.getChildrenUnmodifiable().forEach(e -> images(e, noms));
    }

    /** Le témoin qui a exactement les 64 mêmes points. */
    private static String nom(Image vue) {
        File[] temoins = new File(System.getProperty("essai.temoins", "")).listFiles((d, n) -> n.endsWith(".png"));
        if (temoins != null) for (File f : temoins) if (memeTete(vue, new Image(f.toURI().toString()))) return f.getName().replace(".png", "");
        return "une tête inconnue";
    }

    private static boolean memeTete(Image a, Image b) {
        for (int n = 0; n < 64; n++) if (point(a, n) != point(b, n)) return false;
        return true;
    }

    private static int point(Image i, int n) {
        return i.getPixelReader().getArgb((int) ((n % 8 + 0.5) * i.getWidth() / 8), (int) ((n / 8 + 0.5) * i.getHeight() / 8));
    }

    private interface Geste { void faire() throws IOException; }

    private void partie(Geste pendant) throws IOException, InterruptedException {
        Process jeu = new ProcessBuilder("sleep", "3").start();
        fx(() -> coquille().lanceur().suivreLeJeu(jeu, System.currentTimeMillis(), AppPaths.gameDir()));
        pendant.faire();
        journal("partie en cours, skin-en-jeu.json " + (Files.exists(AppPaths.gameDir().resolve("skin-en-jeu.json")) ? "écrit" : "retiré"));
        jeu.waitFor();
        journal("partie finie");
        dormir(2500);
    }

    private Coquille coquille() { return (Coquille) chercher(stage.getScene().getRoot(), n -> n instanceof Coquille); }

    private static void ouvrirFauxServeur() {
        URI adresse = URI.create(System.getProperty("nyle.skins"));
        try {
            HttpServer faux = HttpServer.create(new InetSocketAddress(adresse.getHost(), adresse.getPort()), 0);
            faux.createContext("/", e -> {
                Path f = Path.of(FAUX).resolve(e.getRequestURI().getPath().substring(1));
                byte[] corps = Files.isRegularFile(f) ? Files.readAllBytes(f) : new byte[0];
                journal("demande " + e.getRequestURI() + " → " + (corps.length > 0 ? 200 : 404));
                e.sendResponseHeaders(corps.length > 0 ? 200 : 404, corps.length > 0 ? corps.length : -1);
                e.getResponseBody().write(corps);
                e.close();
            });
            faux.start();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private void passerA(int n) { fx(() -> switchAccount(AccountStore.list().get(n))); }

    private static String compte() { return AccountStore.active().username(); }

    /** Le fond des mini-jeux affiché, reconnu à son identité. */
    private int scene() {
        int[] v = new int[1];
        fx(() -> v[0] = fond() == null ? 0 : System.identityHashCode(fond()));
        return v[0];
    }

    /** Qui tient l'épée à la toute première image de la scène : le personnage peint est un peu plus large que la couche du guerrier bleu. */
    private String premiereApparence() {
        double[] largeur = new double[1];
        for (int i = 0; i < 1500 && largeur[0] == 0; i++) {
            fx(() -> {
                Node monde = fond() == null ? null : ((Parent) fond()).getChildrenUnmodifiable().get(2);
                if (monde == null || ((Parent) monde).getChildrenUnmodifiable().isEmpty()) return;
                largeur[0] = ((ImageView) ((Parent) ((Parent) monde).getChildrenUnmodifiable().get(3)).getChildrenUnmodifiable().get(0)).getFitWidth();
            });
            dormir(5);
        }
        return largeur[0] == 0 ? "rien" : Math.abs(largeur[0] - PersonnageJoueur.LARGEUR * 1180 * 1.03 / 2360) < 1 ? "le joueur" : "le guerrier bleu";
    }

    private boolean bouge() {
        double[] x = new double[2];
        for (int i = 0; i < 2; i++) {
            int n = i;
            fx(() -> { for (Node e : ((Parent) fond()).getChildrenUnmodifiable()) for (Node f : ((Parent) e).getChildrenUnmodifiable()) x[n] += f.getTranslateX() + f.getTranslateY(); });
            dormir(200);
        }
        return x[0] != x[1];
    }

    private Node fond() { return chercher(stage.getScene().getRoot(), n -> n.getClass().getSimpleName().equals("SceneMinijeux")); }

    private static Node chercher(Node n, Predicate<Node> voulu) {
        if (voulu.test(n)) return n;
        if (n instanceof Parent p) for (Node e : p.getChildrenUnmodifiable()) { Node v = chercher(e, voulu); if (v != null) return v; }
        return null;
    }

    /** Le changement de personnage, image par image ; les fichiers ne s'écrivent qu'à la fin, pour ne pas retenir le fondu. */
    private void filmer() {
        List<WritableImage> film = new ArrayList<>();
        long debut = System.nanoTime();
        StringBuilder instants = new StringBuilder();
        for (int i = 0; i < 16; i++) {
            film.add(prendre(fond(), 1));
            instants.append(' ').append((System.nanoTime() - debut) / 1_000_000);
            dormir(25);
        }
        journal("fondu photographié à (ms) :" + instants);
        for (int i = 0; i < film.size(); i++) ecrire(String.format("2-fondu-%02d", i + 1), film.get(i));
    }

    private void capturer(String nom) { capturer(nom, stage.getScene().getRoot()); }

    private static void capturer(String nom, Node vue) { ecrire(nom, prendre(vue, 2)); }

    private static WritableImage prendre(Node vue, double echelle) {
        WritableImage[] img = new WritableImage[1];
        fx(() -> {
            SnapshotParameters sp = new SnapshotParameters();
            sp.setTransform(Transform.scale(echelle, echelle));
            sp.setFill(Color.TRANSPARENT);
            img[0] = vue.snapshot(sp, null);
        });
        return img[0];
    }

    private static void ecrire(String nom, WritableImage image) {
        try {
            ImageIO.write(SwingFXUtils.fromFXImage(image, null), "png", new File(sortie, nom + ".png"));
            journal("capture " + nom);
        } catch (Exception e) {
            journal("capture " + nom + " impossible : " + e);
        }
    }

    private static void journal(String s) { System.out.println("ESSAI : " + s); }

    private static void dormir(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }

    private static void fx(Runnable r) {
        CountDownLatch l = new CountDownLatch(1);
        Platform.runLater(() -> { try { r.run(); } finally { l.countDown(); } });
        try { l.await(20, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
    }
}
