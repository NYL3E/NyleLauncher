package fr.nylerp.launcher.ui.univers;

import com.google.gson.Gson;
import fr.nylerp.launcher.auth.Account;
import fr.nylerp.launcher.config.ModeDeJeu;
import fr.nylerp.launcher.config.Settings;
import fr.nylerp.launcher.skin.Skin;
import fr.nylerp.launcher.skin.SkinJoueur;
import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.transform.Scale;
import javafx.scene.transform.Shear;
import javafx.stage.Screen;
import javafx.util.Duration;
import org.slf4j.LoggerFactory;

import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * LE FOND DES MINI-JEUX — FELL4ELI charge sur son pont de laine, entre deux bases de BedWars.
 *
 * <p>La scène 3D est rendue couche par couche ({@code images/univers/minijeux}) : une image et son masque par couche, à la
 * place que donne {@code scene.json}. Seuls des nœuds bougent, aucun canevas n'est redessiné : les nuages glissent, les
 * bannières ondulent, le diamant tourne, la poussière d'or passe derrière le héros. Le sol, le héros et l'adversaire
 * partagent la même parallaxe : les pieds ne glissent jamais. La minuterie s'arrête dès que l'univers est caché.
 *
 * <p>L'adversaire de droite porte le skin du joueur connecté ({@link PersonnageJoueur}) ; tant qu'il est inconnu, c'est le guerrier bleu.
 */
final class SceneMinijeux extends Pane {

    private static final String DOSSIER = "/images/univers/minijeux/";
    /** Scène un peu plus grande que la fenêtre : la parallaxe ne découvre jamais un bord. */
    private static final double ZOOM = 1.03;
    /** Largeur de la scène rendue, en pixels ; les boîtes de {@code scene.json} s'y rapportent. */
    private static final int LARGEUR = 2360;
    private static final int GRAINS = 26;
    /** Sous ce rythme, mesuré pendant les premières secondes, le fond reste une image fixe. */
    private static final double RYTHME_MINIMAL = 40;

    /** {@code scene.json} : la boîte (x, y, largeur, hauteur) de chaque couche. */
    private static final class Plan { Map<String, int[]> couches; int[] planche; }
    private record Grain(Rectangle vue, double x, double y, double vitesse, double balancement, double phase, double duree) { }

    private static WeakReference<SceneMinijeux> gardee = new WeakReference<>(null);

    private final double l, h;
    private final Group ciel = new Group(), nuages = new Group(), monde = new Group(), poussiere = new Group(), heros = new Group();
    private final Group adversaire = new Group();
    /** Levée quand le personnage a sa première apparence, ou après un instant : la scène s'ouvre avec elle, sans l'attendre longtemps. */
    private final CompletableFuture<Void> premiere = new CompletableFuture<>();
    /** Le guerrier bleu et sa boîte ; {@code joueur} : le personnage peint qui prend sa place, {@code null} tant qu'il n'y en a pas. */
    private Image guerrier, joueur;
    private int[] boiteGuerrier;
    private volatile Skin porte;
    private int habillage;
    private final Grain[] grains = new Grain[GRAINS];
    private final Shear ondeRouge = new Shear(), ondeBleue = new Shear();
    private final Scale souffle = new Scale(), souffleAdverse = new Scale();
    private ImageView diamant;
    private int[] planche;
    private final AnimationTimer minuterie;
    private boolean actif, prete, figee;
    private long derniere = -1;
    private double temps, cibleX, cibleY, x, y, mesure;
    private int images;

    /** La scène pour ce compte. Quand le compte change, la même passe d'un univers à l'autre : seul le personnage change. */
    static SceneMinijeux pour(double echelle, Account compte) {
        SceneMinijeux s = gardee.get();
        if (s == null || s.l != 1180 * echelle) gardee = new WeakReference<>(s = new SceneMinijeux(echelle));
        s.habiller(compte);
        return s;
    }

    private SceneMinijeux(double echelle) {
        l = 1180 * echelle;
        h = 700 * echelle;
        setPrefSize(l, h);
        setMinSize(l, h);
        setMaxSize(l, h);
        setMouseTransparent(true);
        for (Group g : new Group[]{ciel, nuages, monde, poussiere, heros}) g.setOpacity(0);
        getChildren().addAll(ciel, nuages, monde, poussiere, heros);

        Random r = new Random(1822);
        for (int i = 0; i < GRAINS; i++) {
            double cote = (1.4 + r.nextDouble() * 1.8) * echelle;
            Rectangle v = new Rectangle(cote, cote, Color.web("#fff3c4"));
            v.setOpacity(0);
            grains[i] = new Grain(v, r.nextDouble() * l, h * (0.35 + 0.6 * r.nextDouble()), (7 + r.nextDouble() * 11) * echelle,
                    (6 + r.nextDouble() * 12) * echelle, r.nextDouble(), 7 + r.nextDouble() * 7);
            poussiere.getChildren().add(v);
        }

        minuterie = new AnimationTimer() {
            @Override public void handle(long maintenant) {
                double dt = derniere < 0 ? 0 : Math.min(0.1, (maintenant - derniere) / 1e9);
                derniere = maintenant;
                avancer(dt);
            }
        };
        double sortie = sortie();
        Thread t = new Thread(() -> charger(sortie), "scene-minijeux");
        t.setDaemon(true);
        t.start();
    }

    private static double sortie() {
        try { return Screen.getPrimary().getOutputScaleX(); } catch (Throwable e) { return 1; }
    }

    // ── Chargement (hors du fil d'affichage) ─────────────────────────────────────────────────────

    private void charger(double sortie) {
        long debut = System.nanoTime();
        premiere.completeOnTimeout(null, 1500, TimeUnit.MILLISECONDS);
        try (var lecteur = new InputStreamReader(SceneMinijeux.class.getResourceAsStream(DOSSIER + "scene.json"), StandardCharsets.UTF_8)) {
            Plan plan = new Gson().fromJson(lecteur, Plan.class);
            double finesse = finesse(sortie);
            Map<String, Image> vues = new HashMap<>();
            for (var c : plan.couches.entrySet()) vues.put(c.getKey(), couche(c.getKey(), c.getValue(), finesse, plan.planche));
            long couches = System.nanoTime();
            premiere.join();
            LoggerFactory.getLogger(SceneMinijeux.class).info("Fond des mini-jeux chargé en {} ms, dont {} ms d'attente du personnage",
                    (System.nanoTime() - debut) / 1_000_000, (System.nanoTime() - couches) / 1_000_000);
            Platform.runLater(() -> installer(plan, vues));
        } catch (Throwable e) {
            LoggerFactory.getLogger(SceneMinijeux.class).warn("Fond des mini-jeux non chargé : {}", e.toString());   // le ciel dégradé reste
        }
    }

    /** L'image de la couche, découpée par son masque, à la taille où elle sera montrée. */
    private static Image couche(String nom, int[] boite, double finesse, int[] planche) {
        if (nom.equals("ciel")) return new Image(adresse("ciel.jpg"));
        boolean atlas = nom.equals("diamant");
        int colonnes = atlas ? planche[1] : 1, lignes = atlas ? -(-planche[0] / planche[1]) : 1;
        int w = colonnes * Math.max(1, (int) Math.round(boite[2] * finesse)), v = lignes * Math.max(1, (int) Math.round(boite[3] * finesse));
        Image couleur = new Image(adresse(nom + ".jpg"), w, v, false, true), masque = new Image(adresse(nom + "-a.png"), w, v, false, true);
        if (couleur.isError() || masque.isError()) throw new IllegalStateException("couche illisible : " + nom);
        int[] c = new int[w * v], a = new int[w * v];
        couleur.getPixelReader().getPixels(0, 0, w, v, PixelFormat.getIntArgbPreInstance(), c, 0, w);
        masque.getPixelReader().getPixels(0, 0, w, v, PixelFormat.getIntArgbPreInstance(), a, 0, w);
        for (int i = 0; i < c.length; i++) {
            int o = a[i] & 255, p = c[i];
            c[i] = o << 24 | ((p >> 16 & 255) * o + 127) / 255 << 16 | ((p >> 8 & 255) * o + 127) / 255 << 8 | ((p & 255) * o + 127) / 255;
        }
        WritableImage image = new WritableImage(w, v);
        image.getPixelWriter().setPixels(0, 0, w, v, PixelFormat.getIntArgbPreInstance(), c, 0, w);
        return image;
    }

    private static String adresse(String fichier) { return SceneMinijeux.class.getResource(DOSSIER + fichier).toExternalForm(); }

    private double finesse(double sortie) { return Math.min(1, l * ZOOM / LARGEUR * sortie); }

    /** L'image à sa place : {@code boite} en pixels de la scène (x, y, largeur, hauteur). */
    private ImageView poser(Image image, int... boite) {
        double k = l * ZOOM / LARGEUR;
        ImageView vue = new ImageView(image);
        vue.setFitWidth(boite[2] * k);
        vue.setFitHeight(boite[3] * k);
        vue.setLayoutX(-l * (ZOOM - 1) / 2 + boite[0] * k);
        vue.setLayoutY(-h * (ZOOM - 1) / 2 + boite[1] * k);
        vue.setSmooth(true);
        return vue;
    }

    private void installer(Plan plan, Map<String, Image> vues) {
        Map<String, ImageView> v = new HashMap<>();
        plan.couches.forEach((nom, boite) -> v.put(nom, poser(vues.get(nom), boite)));
        planche = plan.planche;
        diamant = v.get("diamant");
        ciel.getChildren().add(v.get("ciel"));
        nuages.getChildren().add(v.get("nuages"));
        guerrier = vues.get("adversaire");
        boiteGuerrier = plan.couches.get("adversaire");
        adversaire.getChildren().add(personnage());
        monde.getChildren().addAll(v.get("terre"), v.get("banniere-red"), v.get("banniere-blue"), adversaire, v.get("diamant"));
        v.get("banniere-red").getTransforms().add(ondeRouge);                 // l'étoffe tient par le haut
        v.get("banniere-blue").getTransforms().add(ondeBleue);
        souffleAdverse.setPivotY(v.get("adversaire").getLayoutY() + v.get("adversaire").getFitHeight());
        adversaire.getTransforms().add(souffleAdverse);
        ImageView corps = v.get("heros");
        heros.getChildren().add(corps);
        souffle.setPivotX(corps.getLayoutX() + corps.getFitWidth() / 2);
        souffle.setPivotY(corps.getLayoutY() + corps.getFitHeight());         // le pied posé ne bouge pas
        heros.getTransforms().add(souffle);
        tournerDiamant(0);
        for (Group g : new Group[]{ciel, nuages, monde, poussiere, heros}) {
            FadeTransition f = new FadeTransition(Duration.millis(450), g);
            f.setToValue(1);
            f.play();
        }
        prete = true;
    }

    // ── Le personnage du joueur ──────────────────────────────────────────────────────────────────

    /** Donne au personnage le skin de ce compte ; rien n'est repeint s'il le porte déjà. */
    void habiller(Account compte) {
        int tour;
        synchronized (premiere) { tour = ++habillage; }
        double finesse = finesse(sortie());
        if (compte == null) porter(null, tour, finesse);
        else SkinJoueur.officiel().suivre(compte, ModeDeJeu.MINIJEUX, true, skin -> porter(skin, tour, finesse));
    }

    /** Hors du fil d'affichage. {@code null} : skin inconnu, le personnage redevient le guerrier bleu (jamais celui d'un autre compte). */
    private void porter(Skin skin, int tour, double finesse) {
        synchronized (premiere) {
            if (tour != habillage) return;                                   // un autre compte a pris la place
            if (skin != null && skin.equals(porte)) return;                  // il le porte déjà, ou un autre fil est en train de le peindre
            porte = skin;
        }
        Image image = peint(skin, finesse);
        Platform.runLater(() -> { if (skin == porte && image != joueur) changer(image); });
        if (skin == porte) premiere.complete(null);                          // sinon, la scène attend celui qui l'a remplacé
    }

    private static Image peint(Skin skin, double finesse) {
        try {
            return skin == null ? null : PersonnageJoueur.peindre(skin, finesse);
        } catch (Throwable e) {
            LoggerFactory.getLogger(SceneMinijeux.class).warn("Personnage non peint : {}", e.toString());
            return null;
        }
    }

    /** La nouvelle apparence se pose par-dessus l'ancienne, qui s'efface ensuite : jamais de trou, la pose est la même. */
    private void changer(Image nouvelle) {
        joueur = nouvelle;
        if (!prete) return;                                                  // la scène s'ouvrira avec elle
        List<Node> anciens = List.copyOf(adversaire.getChildren());
        ImageView neuf = personnage();
        neuf.setOpacity(0);
        adversaire.getChildren().add(neuf);
        fondu(neuf, 1, () -> anciens.forEach(a -> fondu(a, 0, () -> adversaire.getChildren().remove(a))));
    }

    private static void fondu(Node n, double opacite, Runnable apres) {
        FadeTransition f = new FadeTransition(Duration.millis(300), n);
        f.setToValue(opacite);
        f.setOnFinished(e -> apres.run());
        f.play();
    }

    private ImageView personnage() {
        return joueur == null ? poser(guerrier, boiteGuerrier)
                : poser(joueur, PersonnageJoueur.X, PersonnageJoueur.Y, PersonnageJoueur.LARGEUR, PersonnageJoueur.HAUTEUR);
    }

    private void tournerDiamant(int image) {
        double w = diamant.getImage().getWidth() / planche[1], v = diamant.getImage().getHeight() / -(-planche[0] / planche[1]);
        diamant.setViewport(new Rectangle2D(image % planche[1] * w, image / planche[1] * v, w, v));
    }

    // ── Animation ────────────────────────────────────────────────────────────────────────────────

    /** Position de la souris dans la fenêtre, de −1 à 1 sur chaque axe. */
    void viser(double nx, double ny) {
        cibleX = Math.max(-1, Math.min(1, nx));
        cibleY = Math.max(-1, Math.min(1, ny));
    }

    /** Lance ou reprend l'animation ; sans effet en « animations réduites » ou si la machine ne suit pas. */
    void demarrer() {
        if (actif || figee || Settings.get().animationsReduites) return;
        actif = true;
        derniere = -1;
        mesure = 0;
        images = 0;
        minuterie.start();
    }

    void arreter() {
        if (!actif) return;
        actif = false;
        minuterie.stop();
    }

    private void avancer(double dt) {
        if (!prete) return;
        temps += dt;
        if (surveiller(dt)) return;
        double c = 1 - Math.exp(-3.6 * dt);          // même douceur quel que soit le rythme de l'écran
        x += (cibleX - x) * c;
        y += (cibleY - y) * c;
        glisser(ciel, 0.003, 0);
        glisser(nuages, 0.005, Math.sin(temps * 2 * Math.PI / 90) * l * 0.012);
        glisser(monde, 0.011, 0);
        glisser(heros, 0.011, 0);
        ondeRouge.setX(0.045 * Math.sin(temps * 1.9) + 0.02 * Math.sin(temps * 3.1));
        ondeBleue.setX(0.045 * Math.sin(temps * 1.7 + 1.3) + 0.02 * Math.sin(temps * 2.9));
        souffle.setY(1 + 0.0035 * Math.sin(temps * 2.2));
        souffleAdverse.setY(1 + 0.006 * Math.sin(temps * 2.6 + 1));
        tournerDiamant((int) (temps * 14) % planche[0]);
        diamant.setTranslateY(h * 0.005 * Math.sin(temps * 1.6));
        for (Grain g : grains) {
            double p = (temps / g.duree + g.phase) % 1;
            g.vue.setTranslateX(g.x + Math.sin((temps / g.duree + g.phase) * 2 * Math.PI) * g.balancement - x * l * 0.02);
            g.vue.setTranslateY(g.y - p * g.duree * g.vitesse);
            g.vue.setOpacity(0.75 * Math.sin(Math.PI * p));
        }
    }

    private void glisser(Group g, double part, double derive) {
        g.setTranslateX(-x * l * part + derive);
        g.setTranslateY(-y * h * part);
    }

    /** Mesure le rythme de 0,8 à 3,8 s ; une machine qui ne suit pas garde une image fixe, tout reste fluide autour. */
    private boolean surveiller(double dt) {
        if (mesure > 3.8) return false;
        mesure += dt;
        if (mesure > 0.8) images++;
        if (mesure <= 3.8 || images / 3.0 >= RYTHME_MINIMAL) return false;
        LoggerFactory.getLogger(SceneMinijeux.class).info("Fond des mini-jeux figé : {} images/s", Math.round(images / 3.0));
        figee = true;
        arreter();
        return true;
    }
}
