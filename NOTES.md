# MED-401

## Lancement Allure

- Lancement des tests initials sans erreurs, allure montrant 100 % des tests réussis.

- Après avoir lancer 5 fois les tests d'affilé le test 'dix_jours_de_retard_sur_un_livre_coutent_1_40' à échouer.

Après vérification le test prenait aléatoirement un adhérent enfant, étudiant et adulte pour les penalités mais selon les règles métier : 
***
      if (emprunt.adherent().categorie() == Categorie.ENFANT) {
            return AUCUNE_PENALITE;
        }
***
Un enfant n'a aucune pénalité, j'ai donc ajouter un @EnumSource(value = Categorie.class, names = {"ETUDIANT", "ADULTE"}) avec le parametre @ParameterizedTest pour exclure la valeur enfant de l'énum.
Suppression egalement du <rerunFailingTestsCount>2</rerunFailingTestsCount> pour éviter que le problème revienne.

Les tests se lance sans erreur plusieurs fois d'affilé desormais.

# MED 402

## Ajout CI

- Activation Github Pages
- Ajout de l'étape rapport-allure dans les tests unitaires de la ci
- Ajout du job rapport-allure dans la ci

## Rapport Allure

Le rapport montre historique a chaque merge.

Une tendance est plus utile que un rapport isolé car il montre la trajectoire du projet au lieu d'un instant.
ET montre les dérive progressive et instabilité recurrente. 
Egalement utile pour montrer la qualité fil du temps.