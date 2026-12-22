package fr.nylerp.launcher.ui.univers;

import com.google.gson.Gson;
import fr.nylerp.launcher.config.Settings;
import javafx.animation.AnimationTimer;
import javafx.animation.FadeTransition;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.Group;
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
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * LE FOND DES MINI-JEUX — FELL4ELI charge sur son pont de laine, entre deux bases de BedWars.
 *
 * <p>La scène 3D est rendue couche par couche ({@code images/univers/minijeux}) : une image et son masque par couche, à la
 * place que donne {@code scene.json}. Seuls des nœuds bougent, aucun canevas n'est redessiné : les nuages glissent, les
 * bannières ondulent, le diamant tourne, la poussière d'or passe derrière le héros. Le sol, le héros et l'adversaire
 * partagent la même parallaxe : les pieds ne glissent jamais. La minuterie s'arrête dès que l'univers est caché.
 */
final class SceneMinijeux extends Pane {

    private static final String DOSSIER = "/images/univers/minijeux/";
    /** Scène un peu plus grande que la fenêtre : la parallaxe ne découvre jamais un bord. */
    private static final double ZOOM = 1.03;
    private static final int GRAINS = 26;
    /** Sous ce rythme, mesuré pendant les premières secondes, le fond reste une image fixe. */
    private static final double RYTHME_MINIMAL = 40;

    /** {@code scene.json} : taille de la scène et boîte (x, y, largeur, hauteur) de chaque couche. */
    private static final class Plan { int largeur, hauteur; Map<String, int[]> couches; int[] planche; }
    private record Grain(Rectangle vue, double x, double y, double vitesse, double balancement, double phase, double duree) { }

    private final double l, h;
    private final Group ciel = new Group(), nuages = new Group(), monde = new Group(), poussiere = new Group(), heros = new Group();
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

    SceneMinijeux(double echelle) {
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
        try (var lecteur = new InputStreamReader(SceneMinijeux.class.getResourceAsStream(DOSSIER + "scene.json"), StandardCharsets.UTF_8)) {
            Plan plan = new Gson().fromJson(lecteur, Plan.class);
            double k = l * ZOOM / plan.largeur, finesse = Math.min(1, k * sortie);
            Map<String, Image> vues = new HashMap<>();
            for (var c : plan.couches.entrySet()) vues.put(c.getKey(), couche(c.getKey(), c.getValue(), finesse, plan.planche));
            LoggerFactory.getLogger(SceneMinijeux.class).info("Fond des mini-jeux chargé en {} ms", (System.nanoTime() - debut) / 1_000_000);
            Platform.runLater(() -> installer(plan, vues, k));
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

    private void installer(Plan plan, Map<String, Image> vues, double k) {
        double gauche = -l * (ZOOM - 1) / 2, haut = -h * (ZOOM - 1) / 2;
        Map<String, ImageView> v = new HashMap<>();
        plan.couches.forEach((nom, b) -> {
            ImageView vue = new ImageView(vues.get(nom));
            vue.setFitWidth(b[2] * k);
            vue.setFitHeight(b[3] * k);
            vue.setLayoutX(gauche + b[0] * k);
            vue.setLayoutY(haut + b[1] * k);
            vue.setSmooth(true);
            v.put(nom, vue);
        });
        planche = plan.planche;
        diamant = v.get("diamant");
        ciel.getChildren().add(v.get("ciel"));
        nuages.getChildren().add(v.get("nuages"));
        for (String nom : new String[]{"terre", "banniere-red", "banniere-blue", "adversaire", "diamant"}) monde.getChildren().add(v.get(nom));
        v.get("banniere-red").getTransforms().add(ondeRouge);                 // l'étoffe tient par le haut
        v.get("banniere-blue").getTransforms().add(ondeBleue);
        souffler(v.get("adversaire"), souffleAdverse);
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

    private static void souffler(ImageView vue, Scale s) {
        s.setPivotX(vue.getFitWidth() / 2);
        s.setPivotY(vue.getFitHeight());
        vue.getTransforms().add(s);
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
