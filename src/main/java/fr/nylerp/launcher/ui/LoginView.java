package fr.nylerp.launcher.ui;

import fr.nylerp.launcher.auth.Account;
import fr.nylerp.launcher.auth.AuthErrorExplainer;
import fr.nylerp.launcher.auth.ConnexionCode;
import fr.nylerp.launcher.auth.ConnexionImpossible;
import fr.nylerp.launcher.auth.FenetreNavigateur;
import fr.nylerp.launcher.auth.MicrosoftAuth;
import fr.nylerp.launcher.auth.OfflineAuth;
import fr.nylerp.launcher.auth.PageIntegree;
import fr.nylerp.launcher.fond.Fond;
import fr.nylerp.launcher.ui.compte.Ajuste;
import fr.nylerp.launcher.ui.compte.CarteChoix;
import fr.nylerp.launcher.ui.compte.EtapeNavigateur;
import fr.nylerp.launcher.ui.compte.FondCiel;
import fr.nylerp.launcher.ui.compte.VerifPseudo;
import fr.nylerp.launcher.ui.kit.CarteVerre;
import fr.nylerp.launcher.ui.kit.ChromeFenetre;
import fr.nylerp.launcher.ui.kit.Jetons;
import fr.nylerp.launcher.ui.kit.Polices;
import fr.nylerp.launcher.ui.kit.TitreEclats;
import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.util.Duration;

import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Écran de connexion (refonte 2026-10, lot L4) : le ciel du site, un titre court et DEUX grandes
 * cartes — « J'ai acheté Minecraft » / « Je joue en crack » — avec une seule ligne chacune. Rien
 * d'autre à lire (owner, 16/10 : « simplifie au max, on doit avoir tout de suite envie de passer à
 * la suite »).
 * <ul>
 *   <li>Microsoft → une fenêtre d'Edge ou de Chrome ({@link FenetreNavigateur}), qui tourne hors du launcher et ne peut donc
 *       pas le figer (30/12/2026 : la page intégrée emportait encore le launcher de certains joueurs) ; sans navigateur
 *       utilisable seulement, la page intégrée ({@link MicrosoftAuth#loginWithWebview()}), puis le code ;</li>
 *   <li>« Se connecter avec mon navigateur », sous la carte et toujours là → un code dans le navigateur habituel
 *       ({@link ConnexionCode}) ; si Microsoft le refuse à ce compte, la fenêtre ;</li>
 *   <li>crack → étape « Ton pseudo » : validation {@link OfflineAuth#login(String)} comme avant, puis
 *       vérification que le pseudo n'est pas celui d'un compte acheté (NyleAuth l'imposerait en
 *       premium et refuserait le joueur).</li>
 * </ul>
 * Mode « Ajouter un compte » (multicompte, 3 au plus, limite tenue par {@code LauncherApp} /
 * {@code AccountStore}) quand {@code onBack} n'est pas nul : autre titre et bouton Retour.
 */
public class LoginView extends StackPane {

    private static final String MSG_ERREUR = "#d0475b";

    private final Consumer<Account> onAuthenticated;
    private final StackPane etapes = new StackPane();
    private final HBox etapeChoix;
    private final VBox etapeCrack;
    private final EtapeNavigateur etapeNavigateur = new EtapeNavigateur(this::abandonner);
    /** La connexion Microsoft attendue, quel que soit le chemin ; {@code null} au repos. */
    private CompletableFuture<Account> enCours;
    private final CarteChoix carteMicrosoft;
    private final CarteChoix carteCrack;
    private final TextField champPseudo = new TextField();
    private final Label message = new Label();
    private final Button validerCrack = new Button("Jouer");
    private boolean verificationEnCours;

    public LoginView(Consumer<Account> onAuthenticated) {
        this(onAuthenticated, null);
    }

    /**
     * @param onBack when non-null, the view is in "add an account" mode :
     *               title changes and a back button returns to the main view.
     */
    public LoginView(Consumer<Account> onAuthenticated, Runnable onBack) {
        Polices.charger();
        this.onAuthenticated = onAuthenticated;
        getStyleClass().add("compte-racine");
        getStylesheets().add(LoginView.class.getResource("/css/kit.css").toExternalForm());

        boolean adding = onBack != null;
        TitreEclats titre = new TitreEclats(adding ? "Ajouter un compte" : "Bienvenue",
                TitreEclats.Style.PRINCIPAL, Jetons.rem(2.6), null);

        carteMicrosoft = new CarteChoix(Icons.microsoftLogo(Jetons.rem(1.9)), "J'ai acheté Minecraft", "Compte Microsoft");
        carteMicrosoft.setId("carte-microsoft");
        carteMicrosoft.setSurChoix(this::connexionMicrosoft);

        carteCrack = new CarteChoix(silhouette(Jetons.rem(2.3)), "Je joue en crack", "Gratuit, juste un pseudo");
        carteCrack.setId("carte-crack");

        Button parNavigateur = new Button("Se connecter avec mon navigateur");
        parNavigateur.getStyleClass().addAll("kit-capsule", "kit-capsule-lien");
        parNavigateur.setId("lien-navigateur");
        parNavigateur.setOnAction(e -> connexionParCode());

        etapeChoix = new HBox(Jetons.rem(1.8), new VBox(Jetons.rem(0.7), carteMicrosoft, parNavigateur), carteCrack);
        ((VBox) etapeChoix.getChildren().get(0)).setAlignment(Pos.TOP_CENTER);
        etapeChoix.setAlignment(Pos.TOP_CENTER);
        etapeChoix.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);

        etapeCrack = construireEtapeCrack();
        carteCrack.setSurChoix(() -> montrer(etapeCrack));
        for (Region cachee : new Region[]{etapeCrack, etapeNavigateur}) {
            cachee.setVisible(false);
            cachee.setManaged(false);
        }

        etapes.getChildren().addAll(etapeChoix, etapeCrack, etapeNavigateur);
        sceneProperty().addListener((o, avant, scene) -> { if (scene == null) arreter(); });      // un autre écran a pris la place
        VBox colonne = new VBox(Jetons.rem(1.8), titre, etapes);
        colonne.setAlignment(Pos.CENTER);

        Label version = new Label("v" + fr.nylerp.launcher.update.SelfUpdater.installedVersion());
        version.setFont(Polices.gras(Jetons.rem(0.55)));
        version.setTextFill(Color.rgb(255, 255, 255, 0.75));
        StackPane.setAlignment(version, Pos.BOTTOM_RIGHT);
        StackPane.setMargin(version, new Insets(0, Jetons.rem(0.8), Jetons.rem(0.6), 0));

        getChildren().addAll(new FondCiel(),
                new Ajuste(colonne, new Insets(Jetons.rem(1.2), Jetons.rem(1.2), Jetons.rem(1.6), Jetons.rem(1.2))), version);

        if (adding) {
            Button back = new Button("← Retour");
            back.getStyleClass().add("kit-sortir");
            back.setId("retour-accueil");
            back.setOnAction(e -> onBack.run());
            StackPane.setAlignment(back, Pos.TOP_LEFT);
            // SOUS la barre de la fenêtre (sa poignée capte les clics sur toute la largeur) ; cible de clic d'au moins 40 px
            back.setMinHeight(40);
            back.setPickOnBounds(true);
            StackPane.setMargin(back, new Insets(ChromeFenetre.hauteurBarre() + Jetons.rem(0.2), 0, 0, Jetons.rem(1.0)));
            getChildren().add(back);
        }

        int i = 0;
        for (Node n : new Node[]{titre, carteMicrosoft, carteCrack, parNavigateur}) Animations.enter(n, Duration.millis(80 + (i++) * 70));
    }

    // ── étape « Ton pseudo » ──────────────────────────────────────────────────────────────────────

    private VBox construireEtapeCrack() {
        Label t = new Label("Ton pseudo");
        t.setFont(Polices.noir(Jetons.rem(1.5)));
        t.setTextFill(Jetons.ENCRE);

        champPseudo.getStyleClass().add("kit-champ");
        champPseudo.setId("champ-pseudo");
        champPseudo.setPromptText("Ton pseudo");
        champPseudo.setMaxWidth(Double.MAX_VALUE);
        champPseudo.setOnAction(e -> validerCrack());
        champPseudo.textProperty().addListener((o, a, b) -> cacherMessage());

        message.setFont(Polices.extra(Jetons.rem(0.7)));
        message.setTextFill(Color.web(MSG_ERREUR));
        message.setWrapText(true);
        message.setId("message-pseudo");
        message.setMaxWidth(Jetons.rem(16));
        message.setMinHeight(Region.USE_PREF_SIZE);
        cacherMessage();

        validerCrack.getStyleClass().add("kit-valider");
        validerCrack.setId("valider-crack");
        validerCrack.setMaxWidth(Double.MAX_VALUE);
        validerCrack.setOnAction(e -> validerCrack());

        Label securite = new Label("Mot de passe à choisir en jeu.");
        securite.setFont(Polices.gras(Jetons.rem(0.66)));
        securite.setTextFill(Jetons.ENCRE_3);

        Button retour = new Button("← Retour");
        retour.getStyleClass().add("kit-lien");
        retour.setStyle("-fx-background-color: transparent; -fx-padding: 0; -fx-font-size: " + px(Jetons.rem(0.7)) + ";");
        retour.setId("retour-choix");
        retour.setOnAction(e -> montrer(etapeChoix));

        VBox contenu = new VBox(Jetons.rem(0.7), t, champPseudo, message, validerCrack, securite, retour);
        contenu.setAlignment(Pos.CENTER);
        contenu.setPrefWidth(Jetons.rem(16));

        CarteVerre carte = new CarteVerre(CarteVerre.Variante.OPAQUE, contenu);
        carte.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        VBox etape = new VBox(carte);
        etape.setAlignment(Pos.CENTER);
        etape.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        return etape;
    }

    // ── Microsoft ─────────────────────────────────────────────────────────────────────────────────

    private void connexionMicrosoft() {
        if (FenetreNavigateur.disponible() || PageIntegree.enPanne()) { connexionParFenetre(""); return; }
        montrer(etapeChoix);
        carteMicrosoft.setOccupe(true, "Connexion…");
        carteCrack.setDisable(true);
        suivre(MicrosoftAuth.loginWithWebview());
    }

    /** La page de Microsoft dans une fenêtre d'Edge ou de Chrome ; sans eux, le code. {@code pourquoi} : une phrase, ou rien. */
    private void connexionParFenetre(String pourquoi) {
        if (!FenetreNavigateur.disponible()) { connexionParCode(); return; }
        etapeNavigateur.dire("Compte Microsoft", pourquoi + "Connecte-toi dans la fenêtre qui s'ouvre. Elle se fermera toute seule.")
                .attente().autre("Passer par mon navigateur", this::connexionParCode);
        montrer(etapeNavigateur);
        suivre(FenetreNavigateur.ouvrir());
    }

    private void connexionParCode() {
        etapeNavigateur.dire("Dans ton navigateur", "On prépare la page de Microsoft.").attente();
        montrer(etapeNavigateur);
        CompletableFuture<?>[] celleCi = new CompletableFuture<?>[1];
        CompletableFuture<Account> attente = ConnexionCode.ouvrir(code -> Platform.runLater(() -> {
            if (enCours != celleCi[0]) return;
            etapeNavigateur.dire("Dans ton navigateur", "Vérifie que la page de Microsoft montre bien ce code, accepte, puis connecte-toi.")
                    .code(code.signes()).bouton("Rouvrir la page", () -> etapeNavigateur.ouvrir(code.page())).attente();
            etapeNavigateur.ouvrir(code.page());
        }));
        celleCi[0] = attente;
        suivre(attente);
    }

    /** Attend la fin d'une connexion et en tire la suite. Une nouvelle connexion abandonne la précédente. */
    private void suivre(CompletableFuture<Account> connexion) {
        CompletableFuture<Account> avant = enCours;
        enCours = connexion;
        if (avant != null) avant.cancel(true);
        connexion.whenComplete((compte, erreur) -> Platform.runLater(() -> {
            if (enCours != connexion) return;                     // le joueur a pris un autre chemin
            enCours = null;
            rendreLesCartes();
            if (erreur == null) {
                Fond.afficher(null);                              // il est peut-être encore dans son navigateur
                onAuthenticated.accept(compte);
            } else {
                echec(ConnexionImpossible.de(erreur));
            }
        }));
    }

    private void echec(ConnexionImpossible e) {
        switch (e.motif) {
            case ANNULEE -> montrer(etapeChoix);
            case PAGE_EN_PANNE -> connexionParFenetre("La page ne s'ouvre pas ici, on passe par une autre fenêtre. ");
            case SANS_FENETRE -> connexionParCode();
            case CODE_EXPIRE -> etapeNavigateur.dire("Dans ton navigateur", "Ce code n'est plus valable.")
                    .bouton("Avoir un nouveau code", this::connexionParCode);
            case REFUSEE -> etapeNavigateur.dire("Compte Microsoft", "Tu as répondu non à Microsoft. Si ce n'était pas voulu, recommence.")
                    .bouton("Recommencer", this::connexionMicrosoft);
            case COMPTE_SANS_CODE -> {
                String pourquoi = "Ton compte n'accepte pas le code, mais tu peux te connecter autrement. ";
                if (FenetreNavigateur.disponible()) connexionParFenetre(pourquoi);
                else if (!PageIntegree.enPanne()) connexionMicrosoft();
                else etapeNavigateur.dire("Compte Microsoft", pourquoi + "Installe Google Chrome ou Microsoft Edge, puis relance le launcher.");
            }
            case ERREUR -> {
                montrer(etapeChoix);
                var explication = AuthErrorExplainer.explain(e.getMessage());
                NyleErrorDialog.show(explication.title(), explication.message(), explication.steps(), explication.technical());
            }
        }
    }

    private void abandonner() {
        arreter();
        montrer(etapeChoix);
    }

    private void arreter() {
        CompletableFuture<Account> avant = enCours;
        enCours = null;
        if (avant != null) avant.cancel(true);
        etapeNavigateur.arreter();
        rendreLesCartes();
    }

    private void rendreLesCartes() {
        carteMicrosoft.setOccupe(false, null);
        carteCrack.setDisable(false);
    }

    // ── crack ─────────────────────────────────────────────────────────────────────────────────────

    private void validerCrack() {
        if (verificationEnCours) return;
        Account compte;
        try {
            compte = OfflineAuth.login(champPseudo.getText());
        } catch (IllegalArgumentException ex) {
            afficherMessage("3 à 16 caractères : lettres, chiffres ou _");
            return;
        }
        verificationEnCours = true;
        validerCrack.setText("Un instant…");
        validerCrack.setDisable(true);
        VerifPseudo.verifier(compte.username()).whenComplete((r, e) -> Platform.runLater(() -> {
            verificationEnCours = false;
            validerCrack.setText("Jouer");
            validerCrack.setDisable(false);
            if (r == VerifPseudo.Resultat.ACHETE) {
                afficherMessage("Ce pseudo appartient à un compte acheté. Choisis-en un autre.");
                return;
            }
            onAuthenticated.accept(compte);
        }));
    }

    private void afficherMessage(String texte) {
        message.setText(texte);
        message.setVisible(true);
        message.setManaged(true);
    }

    private void cacherMessage() {
        message.setText("");
        message.setVisible(false);
        message.setManaged(false);
    }

    /** Passe à une étape (les deux cartes, « Ton pseudo », le navigateur), en fondu glissé. */
    private void montrer(Region entrant) {
        if (entrant.isVisible()) return;
        for (Node etape : etapes.getChildren()) {
            etape.setVisible(etape == entrant);
            etape.setManaged(etape == entrant);
        }
        entrant.setOpacity(0);
        entrant.setTranslateY(Jetons.rem(0.6));
        FadeTransition f = new FadeTransition(Duration.millis(260), entrant);
        f.setToValue(1);
        TranslateTransition t = new TranslateTransition(Duration.millis(320), entrant);
        t.setToY(0);
        t.setInterpolator(Jetons.SORTIE);
        new ParallelTransition(f, t).play();
        if (entrant == etapeCrack) Platform.runLater(champPseudo::requestFocus);
        else cacherMessage();
    }

    // ── petits outils ─────────────────────────────────────────────────────────────────────────────

    private static Node silhouette(double taille) {
        SVGPath s = new SVGPath();
        s.setContent("M12 12.2a4.1 4.1 0 1 0 0-8.2 4.1 4.1 0 0 0 0 8.2Zm-7.4 7.6c.6-3.4 3.6-5.6 7.4-5.6s6.8 2.2 7.4 5.6c.1.6-.4 1.2-1 1.2H5.6c-.6 0-1.1-.6-1-1.2Z");
        s.setFill(Jetons.ICONE);
        s.setScaleX(taille / 24);
        s.setScaleY(taille / 24);
        return new StackPane(s);
    }

    private static String px(double v) { return String.format(java.util.Locale.ROOT, "%.1fpx", v); }
}
