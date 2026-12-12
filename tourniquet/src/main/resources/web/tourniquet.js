// Logique de la borne d'entrée (portail = client TCP binaire du serveur central).

// Motifs renvoyés par le serveur (trame ERR) -> message lisible
const MOTIFS = {
  SANS_TICKET: "Aucun ticket disponible pour aujourd'hui",
  CARTE_INCONNUE: "Carte inconnue",
  FORMAT_INVALIDE: "Format d'identifiant invalide",
  CARTE_VIDE: "Identifiant vide"
};

let nbOk = 0;
let nbRefus = 0;
let minuterie = null;
let etatBorne = { id: "T2", connecte: false, serveur: "" };
const passages = [];                 // tous les passages de cette session
const motifsRefus = {};              // motif -> nombre

// ---------- État de la connexion au serveur central ----------
async function actualiserEtat() {
  try {
    etatBorne = await api("GET", "/api/etat");
    set("id-borne", etatBorne.id);
    etat(etatBorne.connecte, etatBorne.connecte ? "Connecté · " + etatBorne.serveur : "Recherche du serveur…");
  } catch (err) {
    etat(false, "Borne injoignable");
  }
}

// ---------- Présenter une carte ----------
document.getElementById("form-passage").addEventListener("submit", async (evenement) => {
  evenement.preventDefault();
  const champ = document.getElementById("carte");
  const erreur = document.getElementById("erreur");
  const saisie = champ.value.trim();
  erreur.textContent = "";

  // Contrôle de saisie côté navigateur (la borne et le serveur contrôlent aussi)
  if (!FORMAT_CARTE.test(saisie)) {
    erreur.textContent = "Format invalide : C majuscule suivi de 3 chiffres (ex. C001)";
    return;
  }

  const bouton = evenement.target.querySelector("button");
  bouton.disabled = true;
  try {
    afficher(await api("POST", "/api/passage", { carte: saisie }));
  } catch (e) {
    erreur.textContent = e.message;
  }
  bouton.disabled = false;
  champ.value = "";
  champ.focus();
  actualiserEtat();
});

function afficher(r) {
  let classe;
  let titre;
  let detail;
  if (r.statut === "OK") {
    classe = "ok";
    titre = "Porte ouverte";
    detail = r.message === "Bon appetit" ? "Bon appétit !" : r.message;
    nbOk++;
  } else if (r.statut === "REFUS") {
    classe = "refus";
    titre = "Accès refusé";
    detail = MOTIFS[r.message] || r.message;
    nbRefus++;
    motifsRefus[detail] = (motifsRefus[detail] || 0) + 1;
  } else {
    classe = "indispo";
    titre = "Service indisponible";
    detail = r.message;
  }
  set("nb-ok", nbOk);
  set("nb-refus", nbRefus);

  document.getElementById("porte").className = "porte " + classe;
  document.getElementById("info").className = "info " + classe;
  set("badge", classe === "ok" ? "✓" : classe === "refus" ? "✕" : "!");
  set("r-titre", titre + " · " + r.carte);
  set("r-detail", detail);

  passages.unshift({ classe: classe, carte: r.carte, titre: titre, detail: detail, quand: new Date() });
  afficherHistorique();

  // La porte se referme après 4 s
  clearTimeout(minuterie);
  minuterie = setTimeout(() => {
    document.getElementById("porte").className = "porte attente";
    document.getElementById("info").className = "info attente";
    set("r-titre", "Présentez votre carte");
    set("r-detail", "à droite ou à gauche si vous avez un ticket du jour.");
  }, 4000);
}

function heureCourte(d) {
  return d.toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit", second: "2-digit" });
}

function afficherHistorique() {
  const liste = document.getElementById("historique");
  liste.innerHTML = "";
  passages.slice(0, 20).forEach((p) => {
    const ligne = document.createElement("li");
    ligne.className = p.classe;
    const rond = document.createElement("span");
    rond.className = "rond-h " + p.classe;
    rond.textContent = p.classe === "ok" ? "✓" : p.classe === "refus" ? "✕" : "!";
    const bloc = document.createElement("span");
    bloc.className = "texte";
    const titre = document.createElement("strong");
    titre.textContent = p.carte;
    bloc.append(titre, document.createTextNode(p.titre + " — " + p.detail));
    const quand = document.createElement("time");
    quand.textContent = "🗓 " + heureCourte(p.quand);
    ligne.append(rond, bloc, quand);
    liste.append(ligne);
  });
}

// ---------- Fenêtres ----------
function ouvrirFenetre(type) {
  const titre = document.getElementById("fenetre-titre");
  const contenu = document.getElementById("fenetre-contenu");
  contenu.innerHTML = "";

  if (type === "historique") {
    titre.textContent = "Historique des passages";
    if (!passages.length) {
      contenu.textContent = "Aucun passage depuis l'ouverture de la borne.";
    } else {
      const table = document.createElement("table");
      table.innerHTML = "<tr><th>Heure</th><th>Carte</th><th>Résultat</th><th>Détail</th></tr>";
      passages.forEach((p) => {
        const tr = document.createElement("tr");
        [heureCourte(p.quand), p.carte, p.titre, p.detail].forEach((v) => {
          const td = document.createElement("td");
          td.textContent = v;
          tr.append(td);
        });
        table.append(tr);
      });
      contenu.append(table);
    }
  } else if (type === "statistiques") {
    titre.textContent = "Statistiques de la borne";
    const total = nbOk + nbRefus;
    const bloc = document.createElement("div");
    bloc.className = "stat";
    [["Passages", total], ["Autorisés", nbOk], ["Taux d'accès", total ? Math.round(100 * nbOk / total) + " %" : "—"]].forEach(([k, v]) => {
      const d = document.createElement("div");
      const s = document.createElement("strong");
      s.textContent = v;
      d.append(s, document.createTextNode(k));
      bloc.append(d);
    });
    contenu.append(bloc);
    const sous = document.createElement("p");
    sous.textContent = Object.keys(motifsRefus).length ? "Motifs de refus :" : "Aucun refus pour le moment.";
    contenu.append(sous);
    Object.entries(motifsRefus).forEach(([motif, n]) => {
      const p = document.createElement("p");
      p.textContent = "• " + motif + " : " + n;
      contenu.append(p);
    });
  } else {
    titre.textContent = "Paramètres de la borne";
    [["Identifiant du tourniquet", etatBorne.id],
     ["Serveur central", etatBorne.serveur || "non trouvé"],
     ["Connexion", etatBorne.connecte ? "connectée" : "recherche en cours (reconnexion automatique toutes les 3 s)"],
     ["Découverte", "annonce UDP multicast du serveur"],
     ["Protocole", "TCP binaire [longueur][type][données] : BONJOUR, PASSAGE → OK / ERR"]].forEach(([k, v]) => {
      const p = document.createElement("p");
      const b = document.createElement("strong");
      b.textContent = k + " : ";
      p.append(b, document.createTextNode(v));
      contenu.append(p);
    });
  }
  document.getElementById("fenetre").classList.remove("cache");
}

function activer(lien) {
  document.querySelectorAll("#navigation a").forEach((l) => l.classList.remove("actif"));
  if (lien) lien.classList.add("actif");
}
document.querySelectorAll("[data-fenetre]").forEach((element) => {
  element.addEventListener("click", (ev) => {
    ev.preventDefault();
    if (element.closest("#navigation")) activer(element);
    ouvrirFenetre(element.dataset.fenetre);
  });
});
document.querySelector('[data-action="accueil"]').addEventListener("click", (ev) => {
  ev.preventDefault();
  activer(ev.currentTarget);
  window.scrollTo({ top: 0, behavior: "smooth" });
});
document.querySelector('[data-action="controle"]').addEventListener("click", (ev) => {
  ev.preventDefault();
  activer(ev.currentTarget);
  document.getElementById("carte").focus();
});
function fermerFenetre() {
  document.getElementById("fenetre").classList.add("cache");
  activer(document.querySelector('[data-action="accueil"]'));
}
document.getElementById("fermer").addEventListener("click", fermerFenetre);
document.getElementById("fenetre").addEventListener("click", (ev) => { if (ev.target.id === "fenetre") fermerFenetre(); });
document.addEventListener("keydown", (ev) => { if (ev.key === "Escape") fermerFenetre(); });

// ---------- Démarrage ----------
actualiserEtat();
setInterval(actualiserEtat, 3000);
document.getElementById("carte").focus();
