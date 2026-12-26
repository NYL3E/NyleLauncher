package fr.nylerp.launcher.auth;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Une connexion Microsoft qui n'a pas abouti, avec ce que l'écran doit en faire. */
public final class ConnexionImpossible extends RuntimeException {

    public enum Motif {
        /** Le joueur a refermé la fenêtre ou choisi un autre chemin : rien à dire. */
        ANNULEE,
        /** La page intégrée est tombée : on passe par une autre fenêtre. */
        PAGE_EN_PANNE,
        /** Ni Edge ni Chrome, ou il ne s'ouvre pas : on passe par le code. */
        SANS_FENETRE,
        /** Le joueur a répondu « non » à Microsoft. */
        REFUSEE,
        /** Le code n'a pas servi à temps. */
        CODE_EXPIRE,
        /** Microsoft n'accepte pas le code pour ce compte : il lui faut la page de connexion. */
        COMPTE_SANS_CODE,
        /** Tout le reste, mis en mots par {@link AuthErrorExplainer}. */
        ERREUR
    }

    public final Motif motif;

    ConnexionImpossible(Motif motif, String detail, Throwable cause) {
        super(detail, cause);
        this.motif = motif;
    }

    ConnexionImpossible(Motif motif, String detail) { this(motif, detail, null); }

    /** Déroule les emballages de {@code CompletableFuture} ; une erreur inconnue devient {@link Motif#ERREUR}. */
    public static ConnexionImpossible de(Throwable t) {
        Throwable c = t;
        while ((c instanceof CompletionException || c instanceof ExecutionException) && c.getCause() != null) c = c.getCause();
        if (c instanceof ConnexionImpossible deja) return deja;
        if (c instanceof CancellationException) return new ConnexionImpossible(Motif.ANNULEE, "annulée");
        Throwable fond = c;
        while (fond.getCause() != null) fond = fond.getCause();
        String detail = c.toString();                                         // toString : une ConnectException n'a pas de message
        return new ConnexionImpossible(Motif.ERREUR, detail.contains(fond.toString()) ? detail : detail + " / " + fond, c);
    }
}
