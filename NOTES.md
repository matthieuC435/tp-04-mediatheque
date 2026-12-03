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

# MED 403

## Ajout de Promethus-docker

Lancement monitoring via docker compose avec docker desktop, sur :
http://localhost:9090 
prometheus montre bien UP en lancant le projet mediatheque.

## Requete

- 1er requete : sum(rate(mediatheque_http_requests_total[1m])) : **17.149**
- 2eme requete : sum(rate(mediatheque_http_requests_total{status=~"5.."}[1m])) / sum(rate(mediatheque_http_requests_total[1m])) : 0
- 3eme requete : histogram_quantile(0.95, sum by (le) (rate(mediatheque_http_request_duration_seconds_bucket[1m]))) : **1.6**

## Correction

- Avant correction : count({__name__=~"mediatheque_http.*"}) montait en continu jusqu'a **167 591 ** 
- Correction dans ServeurApi.java : normalisation des chemins dynamiques en **/api/documents/{code}** et **/api/adherents/{numero}/reservations**.
- Apres correction : le nombre de series reste stable : *30* au lieu de *167 591*