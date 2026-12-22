package fr.nylerp.launcher.univers;

import java.time.ZonedDateTime;
import java.util.Optional;

/**
 * Contrat partagé de la refonte 2026-10 : état de Pokényle piloté à distance (config du Studio,
 * {@code /api/launcher/config}). Implémenté par le lot L7 (client), lu par l'interface (lot L5).
 * Tant que rien n'est branché, {@link #PAR_DEFAUT} décrit un Pokényle pas encore ouvert.
 */
public interface SourceEtatPokenyle {

    /** Vrai si ce joueur peut lancer Pokényle maintenant (ouverture générale ou testeur). */
    boolean ouvertPour(String pseudo);

    /** Date et heure exactes de l'ouverture, si elles sont annoncées. */
    Optional<ZonedDateTime> ouverture();

    /** Libellé affiché quand la date exacte n'est pas connue, par exemple « le 9 janvier ». */
    String libelleOuverture();

    /**
     * Gardé dans le contrat pour ne rien casser, mais l'interface ne le lit plus : le serveur décide, pas le launcher.
     * Un compte crack voit les mêmes écrans qu'un premium (décision de l'owner, 16/10/2026).
     */
    boolean crackAutorise();

    /** Idem : plus lu par l'interface (voir {@link #crackAutorise()}). */
    String messageCrack();

    boolean discordActif();

    String discordUrl();

    /** Rappel appelé (sur n'importe quel fil) quand la config distante change. */
    void surChangement(Runnable rappel);

    /** Activité Discord : identifiant de l'application Discord « NyleLauncher » ({@code discordAppId}), vide = constante du launcher. */
    default String discordAppId() { return ""; }

    /** Activité Discord : vrai = activité même quand le launcher est seul dans la barre système ({@code discordEnFond}). */
    default boolean discordEnFond() { return false; }

    /** Activité Discord : {@code "details"} = en jeu, la liste des membres montre l'univers au lieu du nom ({@code discordStatut}). */
    default String discordStatut() { return ""; }

    /** Activité Discord : image ({@code discordImage}), clé d'image ou adresse https ; vide = la clé « logo ». */
    default String discordImage() { return ""; }

    /** Activité Discord : vrai = pour tous les joueurs ({@code discordPour = "tous"}) ; sinon testeurs seulement. */
    default boolean discordPourTous() { return false; }

    /** Ce pseudo est-il dans la liste des testeurs (distante, ou celle intégrée hors ligne) ? Indépendant de l'ouverture. */
    default boolean estTesteur(String pseudo) { return false; }

    /** Les mini-jeux sont-ils ouverts à tous ({@code minijeuxOuvert}) ? */
    default boolean minijeuxOuverts() { return false; }

    /** Ce qui suit « Ouverture » tant que les mini-jeux sont fermés ({@code minijeuxOuvertureLibelle}). */
    default String libelleOuvertureMinijeux() { return "bientôt"; }

    SourceEtatPokenyle PAR_DEFAUT = new SourceEtatPokenyle() {
        @Override public boolean ouvertPour(String pseudo) { return false; }
        @Override public Optional<ZonedDateTime> ouverture() { return Optional.empty(); }
        @Override public String libelleOuverture() { return "le 9 janvier"; }
        @Override public boolean crackAutorise() { return false; }
        @Override public String messageCrack() {
            return "Pokényle demande pour l'instant un compte Minecraft acheté.";
        }
        @Override public boolean discordActif() { return false; }
        @Override public String discordUrl() { return "https://discord.gg/nyle"; }
        @Override public void surChangement(Runnable rappel) { }
    };
}
