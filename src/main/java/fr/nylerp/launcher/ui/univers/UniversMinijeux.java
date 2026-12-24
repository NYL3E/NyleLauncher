package fr.nylerp.launcher.ui.univers;

import fr.nylerp.launcher.auth.Account;
import fr.nylerp.launcher.config.Settings;
import fr.nylerp.launcher.fond.Fond;
import fr.nylerp.launcher.jeu.LanceurJeu;
import fr.nylerp.launcher.ui.kit.BoutonJouer;
import fr.nylerp.launcher.ui.kit.CarteVerre;
import fr.nylerp.launcher.ui.kit.Jetons;
import fr.nylerp.launcher.ui.kit.Polices;
import fr.nylerp.launcher.univers.AccesMinijeux;
import fr.nylerp.launcher.univers.Services;
import fr.nylerp.launcher.update.ModpackUpdater;
import javafx.animation.FadeTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.effect.BlurType;
import javafx.scene.effect.DropShadow;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;
import javafx.scene.text.Text;
import javafx.util.Duration;

/**
 * L'UNIVERS MINI-JEUX — le BedWars d'abord, d'autres jeux ensuite.
 *
 * <p>Même construction que ses deux voisins : le logo en haut à gauche, le lancement en bas à gauche, un panneau à droite
 * (ici, la liste des jeux). Deux états, comme Pokényle, lus sur {@link AccesMinijeux} : « Jouer » quand ce joueur peut
 * entrer, sinon « Ouverture bientôt » et « Me prévenir ».
 */
public final class UniversMinijeux extends StackPane {

    /** Le couchant de l'univers : en attendant l'image, et dans la vue de repli de la coquille. */
    public static final String CIEL =
            "linear-gradient(to bottom, #1b2f94 0%, #5848bd 26%, #ee86b0 44%, #ffc072 60%, #c9688c 72%, #4b2a74 100%)";

    /** Manette « gamepad-2 » de la banque Lucide (ISC), tracé 24 × 24. */
    private static final String SVG_MANETTE = "M6 11h4M8 9v4M15 12h.01M18 10h.01M17.32 5H6.68a4 4 0 0 0-3.978 3.59c-.006.052-.01.101-.017.152"
            + "C2.604 9.416 2 14.456 2 16a3 3 0 0 0 3 3c1 0 1.5-.5 2-1l1.414-1.414A2 2 0 0 1 9.828 16h4.344a2 2 0 0 1 1.414.586L17 18"
            + "c.5.5 1 1 2 1a3 3 0 0 0 3-3c0-1.545-.604-6.584-.685-7.258-.007-.05-.011-.1-.017-.151A4 4 0 0 0 17.32 5z";

    private final Account compte;
    private final SceneMinijeux scene;
    private final LogoUnivers logo = LogoUnivers.minijeux();
    private final StackPane zoneEtat = new StackPane();
    private final StackPane zoneAction = new StackPane();
    private final BlocLancement blocOuvert;
    private final HBox puces = new HBox(Jetons.rem(0.3));
    private String etatAffiche = "";

    /** Pause du fond demandée par le joueur (bouton du bas) : il reste figé jusqu'à la reprise. */
    private static boolean animationEnPause;

    public UniversMinijeux(double echelle, Account compte, LanceurJeu lanceur) {
        this.compte = compte;
        double l = 1180 * echelle, h = 700 * echelle;
        setPrefSize(l, h);
        setMinSize(l, h);
        setMaxSize(l, h);
        setClip(new Rectangle(l, h));
        setStyle("-fx-background-color: " + CIEL + ";");

        scene = SceneMinijeux.pour(echelle, compte);
        setOnMouseMoved(e -> scene.viser(e.getX() / l * 2 - 1, e.getY() / h * 2 - 1));

        // voiles : le haut (barre de la fenêtre et logo) et le coin du lancement restent lisibles sur la lumière du couchant
        Region voile = new Region();
        voile.setMouseTransparent(true);
        voile.setStyle("-fx-background-color: linear-gradient(to bottom, rgba(70,24,92,0.34) 0%, rgba(70,24,92,0.0) 24%),"
                + "radial-gradient(center 0% 100%, radius 62%, rgba(30,10,40,0.55) 0%, rgba(30,10,40,0.26) 45%, rgba(30,10,40,0.0) 100%);");

        // ── haut gauche : le logo, puis l'état d'ouverture ──
        for (StackPane zone : new StackPane[]{zoneEtat, zoneAction}) {
            zone.setAlignment(Pos.TOP_LEFT);
            zone.setPickOnBounds(false);
            zone.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        }
        VBox haut = new VBox(Jetons.rem(0.55), logo, zoneEtat);
        haut.setAlignment(Pos.TOP_LEFT);
        haut.setPickOnBounds(false);
        haut.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        StackPane.setAlignment(haut, Pos.TOP_LEFT);
        StackPane.setMargin(haut, new Insets(Jetons.rem(3.3), 0, 0, Jetons.rem(1.8)));

        // ── bas gauche : le lancement (même place que NyleRP et Pokényle) ──
        blocOuvert = new BlocLancement(lanceur, false, null, Pos.TOP_LEFT);
        StackPane.setAlignment(zoneAction, Pos.BOTTOM_LEFT);

        // ── droite : les jeux ──
        Region jeux = construireJeux();
        StackPane.setAlignment(jeux, Pos.TOP_RIGHT);
        StackPane.setMargin(jeux, new Insets(Jetons.rem(3.6), Jetons.rem(1.4), 0, 0));

        getChildren().addAll(scene, voile, haut, jeux, zoneAction);
        Services.etatPokenyle.surChangement(() -> Platform.runLater(this::rafraichir));
        lanceur.surVerification(this::montrerPuces);          // le manifeste du pack dit les modes et le nombre de cartes
        lanceur.occupeProperty().addListener((o, avant, occupe) -> {
            if (!occupe && getScene() != null) scene.habiller(compte);        // une partie vient de finir : il a pu y changer de skin
        });
        rafraichir();
    }

    // ── Cycle de vie (coquille) ──────────────────────────────────────────────────────────────────

    /** L'univers devient visible : le fond s'anime. */
    public void afficher() {
        if (!animationEnPause) scene.demarrer();
        scene.habiller(compte);
        rafraichir();
        logo.entrer();
    }

    /** L'univers est caché (autre univers, paramètres, fenêtre rangée) : rien ne tourne. */
    public void cacher() { scene.arreter(); }

    public static boolean animationEnPause() { return animationEnPause; }

    /** Met le fond en pause ou le relance (bouton pause du groupe du bas). */
    public void basculerAnimation() {
        animationEnPause = !animationEnPause;
        if (animationEnPause) scene.arreter(); else scene.demarrer();
    }

    // ── États ────────────────────────────────────────────────────────────────────────────────────

    /** Reconstruit la zone d'action si l'état a changé. */
    private void rafraichir() {
        boolean ouvert = AccesMinijeux.autorise(compte);
        String quand = Services.etatPokenyle.libelleOuvertureMinijeux();
        String cle = ouvert ? "ouvert" : "attente|" + quand;
        if (cle.equals(etatAffiche)) return;
        etatAffiche = cle;
        Node action = blocOuvert;
        zoneEtat.getChildren().clear();
        if (!ouvert) {
            zoneEtat.getChildren().add(capsuleOuverture(quand));
            BoutonJouer prevenir = new BoutonJouer("Me prévenir");
            prevenir.setParticules(true);
            prevenir.setId("principal");
            prevenir.setOnAction(e -> mePrevenir());
            action = prevenir;
        }
        zoneAction.getChildren().setAll(action);
        // la pilule garde 0,62 rem de halo à sa gauche et 0,8 rem dessous : on les retire pour que le bord VISIBLE soit
        // celui du logo, et que le pied tombe sur la ligne de base du groupe son / pause / réglages (1,2 rem)
        StackPane.setMargin(zoneAction, new Insets(0, 0, Jetons.rem(ouvert ? 1.0 : 0.4), Jetons.rem(1.8 - 0.62)));
        action.setOpacity(0);
        FadeTransition f = new FadeTransition(Duration.millis(220), action);
        f.setToValue(1);
        f.play();
    }

    private static Node capsuleOuverture(String quand) {
        Text intitule = new Text("Ouverture");
        intitule.setFont(Polices.extra(Jetons.rem(0.62)));
        intitule.setFill(Color.web("#8fa1c2"));
        Text valeur = new Text(quand.toUpperCase(java.util.Locale.FRENCH));
        valeur.setFont(Polices.titre(Jetons.rem(0.9)));
        valeur.setFill(Jetons.ENCRE);
        HBox capsule = new HBox(Jetons.rem(0.4), intitule, valeur);
        capsule.setAlignment(Pos.CENTER_LEFT);
        capsule.setPadding(new Insets(Jetons.rem(0.45), Jetons.rem(0.9), Jetons.rem(0.45), Jetons.rem(0.9)));
        capsule.setStyle("-fx-background-color: rgba(255,255,255,0.86); -fx-background-radius: 99;"
                + "-fx-border-color: white; -fx-border-radius: 99; -fx-border-width: 1.5;");
        capsule.setEffect(new DropShadow(BlurType.GAUSSIAN, Color.rgb(90, 30, 90, 0.22), Jetons.rem(0.9), 0, 0, Jetons.rem(0.2)));
        capsule.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        return capsule;
    }

    /** Garde les annonces actives (c'est par elles que vient l'alerte d'ouverture) et le confirme, honnêtement. */
    private void mePrevenir() {
        Settings r = Settings.get();
        r.notifications = true;
        r.save();
        Fond.appliquerReglages();
        boolean enFond = r.fondActif && r.demarrageAuto && r.accueilVu;
        Fond.notifier("C'est noté",
                enFond ? "Le launcher te préviendra à l'ouverture des mini-jeux."
                       : "Pour être prévenu, active « Lancer au démarrage » dans les réglages : le launcher doit rester en fond.",
                "minijeux");
    }

    // ── Le panneau des jeux ──────────────────────────────────────────────────────────────────────

    private Region construireJeux() {
        double largeur = Jetons.rem(14.2), interieur = largeur - Jetons.rem(1.6);

        Text titre = new Text("Les jeux");
        titre.setFont(Polices.titre(Jetons.rem(0.95)));
        titre.setFill(Jetons.ENCRE);

        ImageView lit = new ImageView(ImagesDistantes.classpath("/images/univers/logo-minijeux-lit-44-2x.png", 0, 0));
        lit.setFitHeight(Jetons.rem(2.1));
        lit.setPreserveRatio(true);
        lit.setSmooth(true);
        Text but = new Text("Défends ton lit, détruis les autres, sois la dernière équipe debout.");
        but.setFont(Polices.gras(Jetons.rem(0.6)));
        but.setFill(Jetons.ENCRE_2);
        but.setWrappingWidth(interieur - Jetons.rem(1.4));
        montrerPuces();
        VBox bedwars = carteJeu(interieur, ligneTitre(lit, "BedWars", null), but, puces);

        SVGPath manette = new SVGPath();
        manette.setContent(SVG_MANETTE);
        manette.setFill(null);
        manette.setStroke(Jetons.ICONE);
        manette.setStrokeWidth(2);
        manette.setStrokeLineCap(StrokeLineCap.ROUND);
        manette.setStrokeLineJoin(StrokeLineJoin.ROUND);
        Group trace = new Group(new Rectangle(24, 24, Color.TRANSPARENT), manette);
        double cote = Jetons.rem(1.15);
        trace.setScaleX(cote / 24);
        trace.setScaleY(cote / 24);
        StackPane cadre = new StackPane(trace);
        cadre.setMinSize(cote, cote);
        cadre.setPrefSize(cote, cote);
        cadre.setMaxSize(cote, cote);
        VBox autres = carteJeu(interieur, ligneTitre(cadre, "D'autres jeux", "Bientôt"));

        VBox contenu = new VBox(Jetons.rem(0.6), titre, bedwars, autres);
        CarteVerre carte = new CarteVerre(CarteVerre.Variante.CLAIRE, contenu);
        carte.setPadding(new Insets(Jetons.rem(0.8)));
        carte.setPrefWidth(largeur);
        carte.setMaxWidth(largeur);
        carte.setMaxHeight(Region.USE_PREF_SIZE);
        return carte;
    }

    /** Les modes et le nombre de cartes du BedWars, tels que le pack les annonce ; rien d'inventé s'il ne dit rien. */
    private void montrerPuces() {
        var jeu = ModpackUpdater.jeu("bedwars");
        puces.getChildren().clear();
        if (jeu != null && jeu.modes != null) for (String mode : jeu.modes) puces.getChildren().add(puce(mode));
        if (jeu != null && jeu.cartes > 0) puces.getChildren().add(puce(jeu.cartes + (jeu.cartes > 1 ? " cartes" : " carte")));
        puces.setVisible(!puces.getChildren().isEmpty());
        puces.setManaged(puces.isVisible());
    }

    private static HBox ligneTitre(Node icone, String nom, String etiquette) {
        Text t = new Text(nom);
        t.setFont(Polices.noir(Jetons.rem(etiquette == null ? 0.95 : 0.72)));
        t.setFill(Jetons.ENCRE);
        HBox ligne = new HBox(Jetons.rem(0.45), icone, t);
        ligne.setAlignment(Pos.CENTER_LEFT);
        if (etiquette != null) {
            Region pousse = new Region();
            HBox.setHgrow(pousse, Priority.ALWAYS);
            ligne.getChildren().addAll(pousse, puce(etiquette));
        }
        return ligne;
    }

    private static VBox carteJeu(double largeur, Node... contenu) {
        VBox v = new VBox(Jetons.rem(0.45), contenu);
        v.setPadding(new Insets(Jetons.rem(0.7)));
        v.setStyle("-fx-background-color: rgba(255,255,255,0.85); -fx-background-radius: 12;");
        v.setPrefWidth(largeur);
        v.setMaxWidth(largeur);
        return v;
    }

    private static Label puce(String s) {
        Label l = new Label(s);
        l.setFont(Polices.extra(Jetons.rem(0.5)));
        l.setTextFill(Jetons.ENCRE_2);
        l.setPadding(new Insets(Jetons.rem(0.12), Jetons.rem(0.5), Jetons.rem(0.12), Jetons.rem(0.5)));
        l.setStyle("-fx-background-color: #e6eefa; -fx-background-radius: 99;");
        return l;
    }
}
