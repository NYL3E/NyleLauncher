package fr.nylerp.launcher.jeu;

import fr.nylerp.launcher.config.AppPaths;

import java.nio.file.Path;

/**
 * Un Minecraft lancé par le launcher tourne-t-il ? Le jeu s'exécute toujours avec le Java que le launcher installe
 * sous sa racine ({@code runtime/jdk-21}, voir {@code JavaRuntime}) : il suffit de chercher un processus dont
 * l'exécutable est là. {@code ProcessHandle.Info.command()} est disponible sur Windows, macOS et Linux pour les
 * processus de l'utilisateur. Voit aussi un jeu lancé par une instance PRÉCÉDENTE du launcher (fermée puis rouverte
 * pendant la partie), que le fil de surveillance de l'instance courante ne connaît pas.
 *
 * <p>Sert au pré-téléchargement (ne pas prendre la bande passante d'une partie) et, depuis le 12/12/2026, aux gestes
 * qui réécrivent le dossier du jeu (Jouer, Mettre à jour, Réparer, Tout supprimer) : jamais sous un jeu ouvert.
 * Coûteux sous Windows (quelques centaines de millisecondes) : à appeler hors du fil JavaFX.
 */
public final class JeuOuvert {

    private JeuOuvert() {}

    public static boolean enCours() {
        try {
            String runtime = AppPaths.rootDir().resolve("runtime").toAbsolutePath().normalize().toString();
            return ProcessHandle.allProcesses()
                    .anyMatch(p -> p.info().command().map(c -> Path.of(c).toAbsolutePath().normalize().toString()
                            .startsWith(runtime)).orElse(false));
        } catch (Exception e) {
            return false;
        }
    }

    /** Ce que le launcher répond quand on veut toucher au jeu pendant qu'il tourne. */
    public static final String MESSAGE = "Le jeu est encore ouvert : ferme-le d'abord.";
}
