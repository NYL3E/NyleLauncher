package fr.nylerp.launcher.univers;

import fr.nylerp.launcher.auth.Account;
import fr.nylerp.launcher.ui.SelecteurMode;

/**
 * Règle unique « ce compte peut-il lancer les mini-jeux maintenant ? » : ouverture générale (clé distante
 * {@code minijeuxOuvert}), testeur de la liste distante, ou testeur historique de {@link SelecteurMode}. Les autres
 * voient l'univers et peuvent demander à être prévenus.
 *
 * <p>Comme {@link AccesPokenyle}, c'est l'affichage du launcher qui en dépend, pas la sécurité : c'est le serveur qui
 * décide qui entre.
 */
public final class AccesMinijeux {

    private AccesMinijeux() { }

    public static boolean autorise(Account compte) {
        SourceEtatPokenyle etat = Services.etatPokenyle;
        if (etat.minijeuxOuverts()) return true;
        if (compte == null || compte.username() == null) return false;
        return etat.estTesteur(compte.username()) || SelecteurMode.estAutorise(compte);
    }
}
