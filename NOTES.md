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

# MED 404

## Tableau de bord Grafana

Connexion sur http://localhost:3000 avec la source de donnees Prometheus

Creation du tableau de bord **Médiathèque API** avec 3 panneaux par route '{{path}}' :
- **Debit par route** : 'sum by (path) (rate(mediatheque_http_requests_total[1m]))'
- **Taux d'erreurs 5xx par route** : '(sum by (path) (rate(mediatheque_http_requests_total{status=~"5.."}[1m])) or (sum by (path) (rate(mediatheque_http_requests_total[1m])) * 0)) / sum by (path) (rate(mediatheque_http_requests_total[1m])) * 100'
- **P95 des temps de reponse par route** : 'histogram_quantile(0.95, sum by (le, path) (rate(mediatheque_http_request_duration_seconds_bucket[1m])))'

Export du tableau de bord en JSON dans 'monitoring/grafana/dashboards/mediatheque-api.json' 

## Regle d'alerte

Creation de la regle d'alerte **Latence P95 recherche elevee** (P95 sur '/api/documents' > '0.3' s pendant '1m') :
- Requete : 'histogram_quantile(0.95, sum by (le) (rate(mediatheque_http_request_duration_seconds_bucket{path="/api/documents"}[1m])))'
- Export en YAML dans 'monitoring/grafana/provisioning/alerting/latence-recherche.yml'.

Test avec la regression du TP 3 ('synchronized' + calcul des accents a chaque recherche dans 'Catalogue.java', charge 'perf/recherche.jmx') :
- Passage de l'alerte a l'etat **Firing** : **16:02** quelque seconde apres le lancement des requetes.
- Retour a l'etat **Normal** apres restauration de 'Catalogue.java' et redemarrage de l'API : **16:04** immédiatemment également.

Avec cette alerte en place, l'equipe technique / d'exploitation aurait decouvert la regression des les premieres minutes suivant le deploiement en production (des qu'une charge de recherche depasse 300 ms pendant 1 minute).