package fr.nylerp.launcher.ui.compte;

import fr.nylerp.launcher.annonces.Annonces;
import fr.nylerp.launcher.ui.CubeSpinner;
import fr.nylerp.launcher.ui.kit.CarteVerre;
import fr.nylerp.launcher.ui.kit.Jetons;
import fr.nylerp.launcher.ui.kit.Polices;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.TextAlignment;

import java.util.Locale;
import java.util.function.Consumer;

/**
 * L'étape « ça se passe dans une autre fenêtre » de l'écran de connexion : une phrase, et selon le moment un code à comparer, un
 * bouton, une attente, un autre chemin. {@link #dire} repart toujours d'une carte vide : un état n'hérite rien du précédent.
 */
public final class EtapeNavigateur extends VBox {

    /** Ouvre une page dans le navigateur du joueur. Remplacé par les essais, pour ne rien ouvrir chez celui qui les lance. */
    static Consumer<String> ouvreur = Annonces::ouvrirUrl;

    private final Label titre = new Label();
    private final Label phrase = new Label();
    private final Label code = new Label();
    private final Button bouton = new Button();
    private final Button autre = new Button();
    private final CubeSpinner cubes = new CubeSpinner(Jetons.rem(1.5), Jetons.ACTIF);
    private final HBox attente;

    public EtapeNavigateur(Runnable retour) {
        titre.setFont(Polices.noir(Jetons.rem(1.5)));
        titre.setTextFill(Jetons.ENCRE);

        phrase.setFont(Polices.gras(Jetons.rem(0.86)));
        phrase.setTextFill(Jetons.ENCRE_2);
        phrase.setWrapText(true);
        phrase.setTextAlignment(TextAlignment.CENTER);
        phrase.setAlignment(Pos.CENTER);
        phrase.setMinHeight(Region.USE_PREF_SIZE);
        phrase.setId("navigateur-phrase");

        code.setFont(Polices.noir(Jetons.rem(2.1)));
        code.setTextFill(Jetons.ENCRE);
        code.setAlignment(Pos.CENTER);
        code.setMaxWidth(Double.MAX_VALUE);
        code.setPadding(new Insets(Jetons.rem(0.35), 0, Jetons.rem(0.35), 0));
        code.setBackground(new Background(new BackgroundFill(Jetons.CIEL, new CornerRadii(Jetons.rem(0.7)), Insets.EMPTY)));
        code.setId("navigateur-code");

        bouton.getStyleClass().add("kit-valider");
        bouton.setMaxWidth(Double.MAX_VALUE);
        bouton.setId("navigateur-bouton");

        Label patience = new Label("On t'attend…");
        patience.setFont(Polices.extra(Jetons.rem(0.8)));
        patience.setTextFill(Jetons.ENCRE_3);
        attente = new HBox(Jetons.rem(0.6), cubes, patience);
        attente.setAlignment(Pos.CENTER);
        attente.setPadding(new Insets(Jetons.rem(0.3), 0, Jetons.rem(0.3), 0));

        lien(autre, "navigateur-autre");
        Button partir = new Button("← Retour");
        lien(partir, "navigateur-retour");
        partir.setOnAction(e -> retour.run());

        VBox contenu = new VBox(Jetons.rem(0.8), titre, phrase, code, bouton, attente, autre, partir);
        contenu.setAlignment(Pos.CENTER);
        contenu.setPrefWidth(Jetons.rem(19));
        CarteVerre carte = new CarteVerre(CarteVerre.Variante.OPAQUE, contenu);
        carte.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        getChildren().add(carte);
        setAlignment(Pos.CENTER);
        setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        dire("", "");
    }

    private static void lien(Button b, String id) {
        b.getStyleClass().add("kit-lien");
        b.setStyle("-fx-background-color: transparent; -fx-padding: 0; -fx-font-size: "
                + String.format(Locale.ROOT, "%.1fpx", Jetons.rem(0.8)) + ";");
        b.setId(id);
    }

    /** Un nouvel état : ce titre, cette phrase, et rien d'autre. */
    public EtapeNavigateur dire(String titre, String phrase) {
        this.titre.setText(titre);
        this.phrase.setText(phrase);
        montrer(code, false);
        montrer(bouton, false);
        montrer(autre, false);
        montrer(attente, false);
        cubes.stop();
        return this;
    }

    public EtapeNavigateur code(String signes) {
        code.setText(signes);
        return montrer(code, true);
    }

    public EtapeNavigateur bouton(String texte, Runnable action) { return poser(bouton, texte, action); }

    /** Un autre chemin, en lien discret. */
    public EtapeNavigateur autre(String texte, Runnable action) { return poser(autre, texte, action); }

    public EtapeNavigateur attente() {
        cubes.start();
        return montrer(attente, true);
    }

    /** L'écran s'en va : plus rien ne doit bouger. */
    public void arreter() { cubes.stop(); }

    public void ouvrir(String page) { ouvreur.accept(page); }

    private EtapeNavigateur poser(Button b, String texte, Runnable action) {
        b.setText(texte);
        b.setOnAction(e -> action.run());
        return montrer(b, true);
    }

    private EtapeNavigateur montrer(Region r, boolean oui) {
        r.setVisible(oui);
        r.setManaged(oui);
        return this;
    }
}
