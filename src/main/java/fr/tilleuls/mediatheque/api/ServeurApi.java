package fr.tilleuls.mediatheque.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fr.tilleuls.mediatheque.catalogue.Catalogue;
import fr.tilleuls.mediatheque.emprunt.EmpruntRefuseException;
import fr.tilleuls.mediatheque.emprunt.EmpruntRepository;
import fr.tilleuls.mediatheque.emprunt.ServiceEmprunt;
import fr.tilleuls.mediatheque.model.Adherent;
import fr.tilleuls.mediatheque.model.Document;
import fr.tilleuls.mediatheque.model.Emprunt;
import fr.tilleuls.mediatheque.model.Reservation;
import fr.tilleuls.mediatheque.reservation.ReservationRefuseeException;
import fr.tilleuls.mediatheque.reservation.ReservationRepository;
import fr.tilleuls.mediatheque.reservation.ServiceReservation;
import io.prometheus.metrics.core.metrics.Counter;
import io.prometheus.metrics.core.metrics.Histogram;
import io.prometheus.metrics.expositionformats.PrometheusTextFormatWriter;
import io.prometheus.metrics.instrumentation.jvm.JvmMetrics;
import io.prometheus.metrics.model.registry.PrometheusRegistry;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * API HTTP de la médiathèque, pour le portail web de la ville. Contrat : docs/API.md
 */
public class ServeurApi {

    private static final int RESULTATS_MAX = 20;
    private static final int LONGUEUR_MIN_RECHERCHE = 3;
    private static final String ORIGINE_PORTAIL = "https://portail.ville-les-tilleuls.example";

    private final HttpServer serveur;
    private final ExecutorService executeur = Executors.newFixedThreadPool(32);
    private final PrometheusRegistry registre = new PrometheusRegistry();
    private final Counter requetes = Counter.builder()
            .name("mediatheque_http_requests_total")
            .help("Requêtes HTTP reçues par l'API")
            .labelNames("method", "path", "status")
            .register(registre);
    private final Histogram durees = Histogram.builder()
            .name("mediatheque_http_request_duration_seconds")
            .help("Durée de traitement des requêtes HTTP, en secondes")
            .labelNames("method", "path")
            .classicOnly()
            .classicUpperBounds(0.005, 0.01, 0.025, 0.05, 0.1, 0.2, 0.3, 0.5, 1, 2.5, 5)
            .register(registre);

    private final ObjectMapper json = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private final Catalogue catalogue;
    private final Map<String, Adherent> adherents;
    private final EmpruntRepository emprunts;
    private final ReservationRepository reservations;
    private final ServiceEmprunt serviceEmprunt;
    private final ServiceReservation serviceReservation;

    record DocumentJson(String code, String titre, String type, boolean disponible) {
    }

    record EmpruntJson(String adherent, String document, LocalDate dateEmprunt, LocalDate dateRetourPrevue) {
    }

    record ReservationJson(String adherent, String document, String statut, LocalDate dateReservation,
                           LocalDate dateLimiteRetrait) {
    }

    record Erreur(String erreur) {
    }

    public ServeurApi(int port, Catalogue catalogue, Map<String, Adherent> adherents,
                      EmpruntRepository emprunts, ReservationRepository reservations,
                      ServiceEmprunt serviceEmprunt, ServiceReservation serviceReservation) throws IOException {
        this.catalogue = catalogue;
        this.adherents = adherents;
        this.emprunts = emprunts;
        this.reservations = reservations;
        this.serviceEmprunt = serviceEmprunt;
        this.serviceReservation = serviceReservation;
        this.serveur = HttpServer.create(new InetSocketAddress(port), 0);
        serveur.setExecutor(executeur);
        JvmMetrics.builder().register(registre);
        serveur.createContext("/", this::traiter);
    }

    public void demarrer() {
        serveur.start();
    }

    public void arreter() {
        serveur.stop(0);
        executeur.shutdownNow();
    }

    public int port() {
        return serveur.getAddress().getPort();
    }

    private void traiter(HttpExchange echange) throws IOException {
        long debut = System.nanoTime();
        try {
            router(echange);
        } catch (RuntimeException e) {
            repondre(echange, 500, new Erreur("Erreur interne"));
        } finally {
            String methode = echange.getRequestMethod();
            String chemin = normalizePath(echange.getRequestURI().getPath());
            requetes.labelValues(methode, chemin, String.valueOf(echange.getResponseCode())).inc();
            durees.labelValues(methode, chemin).observe((System.nanoTime() - debut) / 1e9);
            echange.close();
        }
    }

    private void router(HttpExchange echange) throws IOException {
        String methode = echange.getRequestMethod();
        String chemin = normalizePath(echange.getRequestURI().getPath());
        if (chemin.equals("/") && methode.equals("GET")) {
            accueil(echange);
        } else if (chemin.equals("/metrics") && methode.equals("GET")) {
            metriques(echange);
        } else if (chemin.equals("/health") && methode.equals("GET")) {
            repondre(echange, 200, Map.of("status", "UP"));
        } else if (chemin.equals("/api/documents") && methode.equals("GET")) {
            rechercher(echange);
        } else if (chemin.startsWith("/api/documents/") && methode.equals("GET")) {
            document(echange, chemin.substring("/api/documents/".length()));
        } else if (chemin.equals("/api/emprunts") && methode.equals("POST")) {
            emprunter(echange);
        } else if (chemin.equals("/api/reservations") && methode.equals("POST")) {
            reserver(echange);
        } else if (chemin.startsWith("/api/adherents/") && chemin.endsWith("/reservations") && methode.equals("GET")) {
            String numero = chemin.substring("/api/adherents/".length(), chemin.length() - "/reservations".length());
            reservationsDe(echange, numero);
        } else {
            repondre(echange, 404, new Erreur("Ressource inconnue : " + methode + " " + chemin));
        }
    }

    private void accueil(HttpExchange echange) throws IOException {
        String page = """
                <!DOCTYPE html>
                <html lang="fr">
                <head><meta charset="utf-8"><title>Médiathèque Les Tilleuls - API</title></head>
                <body>
                <h1>Médiathèque Les Tilleuls - API</h1>
                <ul>
                <li><a href="/health">/health</a></li>
                <li><a href="/api/documents?titre=jardin">/api/documents?titre=jardin</a></li>
                <li><a href="/api/documents/L-00001">/api/documents/L-00001</a></li>
                <li><a href="/api/adherents/A-0001/reservations">/api/adherents/A-0001/reservations</a></li>
                </ul>
                </body>
                </html>
                """;
        envoyer(echange, 200, "text/html; charset=utf-8", page.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Métriques au format texte de Prometheus.
     */
    private void metriques(HttpExchange echange) throws IOException {
        ByteArrayOutputStream sortie = new ByteArrayOutputStream();
        new PrometheusTextFormatWriter(false).write(sortie, registre.scrape());
        envoyer(echange, 200, PrometheusTextFormatWriter.CONTENT_TYPE, sortie.toByteArray());
    }

    private void rechercher(HttpExchange echange) throws IOException {
        String titre = parametre(echange, "titre").orElse("");
        if (titre.length() < LONGUEUR_MIN_RECHERCHE) {
            repondre(echange, 400, new Erreur("Le paramètre titre doit faire au moins "
                    + LONGUEUR_MIN_RECHERCHE + " caractères"));
            return;
        }
        List<DocumentJson> resultats = catalogue.rechercherParTitre(titre, RESULTATS_MAX).stream()
                .map(this::versJson)
                .toList();
        repondre(echange, 200, resultats);
    }

    private void document(HttpExchange echange, String code) throws IOException {
        Optional<Document> document = catalogue.parCode(code);
        if (document.isEmpty()) {
            repondre(echange, 404, new Erreur("Document inconnu : " + code));
            return;
        }
        repondre(echange, 200, versJson(document.get()));
    }

    private void emprunter(HttpExchange echange) throws IOException {
        Optional<Demande> demande = lireDemande(echange);
        if (demande.isEmpty()) {
            return;
        }
        try {
            Emprunt emprunt = serviceEmprunt.emprunter(demande.get().adherent(), demande.get().document());
            repondre(echange, 201, new EmpruntJson(emprunt.adherent().numero(), emprunt.document().code(),
                    emprunt.dateEmprunt(), emprunt.dateRetourPrevue()));
        } catch (EmpruntRefuseException e) {
            repondre(echange, 409, new Erreur(e.getMessage()));
        }
    }

    private void reserver(HttpExchange echange) throws IOException {
        Optional<Demande> demande = lireDemande(echange);
        if (demande.isEmpty()) {
            return;
        }
        try {
            Reservation reservation = serviceReservation.reserver(demande.get().adherent(), demande.get().document());
            repondre(echange, 201, versJson(reservation));
        } catch (ReservationRefuseeException e) {
            repondre(echange, 409, new Erreur(e.getMessage()));
        }
    }

    private void reservationsDe(HttpExchange echange, String numero) throws IOException {
        if (!adherents.containsKey(numero)) {
            repondre(echange, 404, new Erreur("Adhérent inconnu : " + numero));
            return;
        }
        repondre(echange, 200, reservations.deLAdherent(numero).stream().map(this::versJson).toList());
    }

    private record Demande(Adherent adherent, Document document) {
    }

    /**
     * Lit un corps {"adherent": "...", "document": "..."}. Répond 400 ou 404 et renvoie vide si la
     * demande n'est pas valable.
     */
    private Optional<Demande> lireDemande(HttpExchange echange) throws IOException {
        Map<?, ?> corps;
        try (InputStream entree = echange.getRequestBody()) {
            corps = json.readValue(entree, Map.class);
        } catch (IOException e) {
            repondre(echange, 400, new Erreur("Corps JSON invalide"));
            return Optional.empty();
        }
        if (!(corps.get("adherent") instanceof String numero) || !(corps.get("document") instanceof String code)) {
            repondre(echange, 400, new Erreur("Les champs adherent et document sont obligatoires"));
            return Optional.empty();
        }
        Adherent adherent = adherents.get(numero);
        if (adherent == null) {
            repondre(echange, 404, new Erreur("Adhérent inconnu : " + numero));
            return Optional.empty();
        }
        Optional<Document> document = catalogue.parCode(code);
        if (document.isEmpty()) {
            repondre(echange, 404, new Erreur("Document inconnu : " + code));
            return Optional.empty();
        }
        return Optional.of(new Demande(adherent, document.get()));
    }

    private DocumentJson versJson(Document document) {
        return new DocumentJson(document.code(), document.titre(), document.type().name(),
                !emprunts.estEmprunte(document.code()));
    }

    private ReservationJson versJson(Reservation reservation) {
        return new ReservationJson(reservation.adherent().numero(), reservation.document().code(),
                reservation.statut().name(), reservation.dateReservation(), reservation.dateLimiteRetrait());
    }

    private Optional<String> parametre(HttpExchange echange, String nom) {
        String requete = echange.getRequestURI().getRawQuery();
        if (requete == null) {
            return Optional.empty();
        }
        for (String paire : requete.split("&")) {
            int egal = paire.indexOf('=');
            if (egal > 0 && paire.substring(0, egal).equals(nom)) {
                return Optional.of(URLDecoder.decode(paire.substring(egal + 1), StandardCharsets.UTF_8));
            }
        }
        return Optional.empty();
    }

    private void repondre(HttpExchange echange, int statut, Object corps) throws IOException {
        envoyer(echange, statut, "application/json; charset=utf-8", json.writeValueAsBytes(corps));
    }

    private void envoyer(HttpExchange echange, int statut, String type, byte[] corps) throws IOException {
        Headers entetes = echange.getResponseHeaders();
        entetes.set("Content-Type", type);
        entetes.set("Access-Control-Allow-Origin", ORIGINE_PORTAIL);
        entetes.set("Vary", "Origin");
        entetes.set("X-Content-Type-Options", "nosniff");
        // Les réponses (disponibilité, réservations) changent à chaque emprunt : pas de cache.
        entetes.set("Cache-Control", "no-store");
        if (type.startsWith("text/html")) {
            entetes.set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
            entetes.set("X-Frame-Options", "DENY");
        }
        echange.sendResponseHeaders(statut, corps.length);
        try (OutputStream sortie = echange.getResponseBody()) {
            sortie.write(corps);
        }
    }

    private static String normalizePath(String chemin) {
        if (chemin.startsWith("/api/documents/")) {
            return "/api/documents/{code}";
        }
        if (chemin.startsWith("/api/adherents/") && chemin.endsWith("/reservations")) {
            return "/api/adherents/{numero}/reservations";
        }
        return chemin;
    }
}
