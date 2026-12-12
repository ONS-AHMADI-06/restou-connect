// Logique de la page gestionnaire (design tableau de bord).
// Données : gRPC Statistiques (indicateurs) + flux serveur SuivreVentes (activité en direct).

// ---------- Mémoire du navigateur (localStorage) ----------
function dateIso(d) {
  return d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0") + "-" + String(d.getDate()).padStart(2, "0");
}
const AUJOURDHUI = dateIso(new Date());

function lireMemoire(cle, defaut) {
  try { return JSON.parse(localStorage.getItem(cle)) ?? defaut; } catch (e) { return defaut; }
}
function ecrireMemoire(cle, valeur) {
  try { localStorage.setItem(cle, JSON.stringify(valeur)); } catch (e) { /* stockage indisponible */ }
}

// Compteurs du jour (créations et recharges faites ici, ventes reçues en direct)
const operations = lireMemoire("operations-" + AUJOURDHUI, { creations: 0, recharges: 0, ventes: 0 });
function compterOperation(type, nombre) {
  operations[type] += (nombre === undefined ? 1 : nombre);
  ecrireMemoire("operations-" + AUJOURDHUI, operations);
  dessinerRepartition();
}

let valeursInitiales = null;  // statistiques à l'ouverture de la page
let alertesNonLues = 0;

// ---------- Indicateurs ----------
async function statistiques() {
  try {
    const s = await api("GET", "/api/statistiques");
    if (!valeursInitiales) valeursInitiales = s;

    set("k-ventes", s.ventesDuJour);
    set("k-recette", dt(s.recetteMillimes).replace(" DT", ""));
    set("k-cartes", s.nombreCartes);
    set("k-regles", s.lmax + " / " + dt(s.seuilAlerteMillimes).replace(" DT", ""));
    set("k-tourniquets", s.tourniquets.length);

    const etiquette = document.getElementById("k-tourniquets-etat");
    etiquette.className = "etiquette " + (s.tourniquets.length ? "ok" : "ko");
    etiquette.textContent = s.tourniquets.length ? s.tourniquets.join(", ") : "Non connecté";

    set("k-ventes-t", "↑ +" + (s.ventesDuJour - valeursInitiales.ventesDuJour) + " vs ouverture");
    set("k-recette-t", "↑ +" + dt(s.recetteMillimes - valeursInitiales.recetteMillimes).replace(" DT", "") + " DT vs ouverture");
    set("k-cartes-t", "↑ +" + (s.nombreCartes - valeursInitiales.nombreCartes) + " nouvelle(s)");

    // Jauge : Lmax rapporté à 5
    document.getElementById("jauge-val").setAttribute("stroke-dasharray", Math.min(100, s.lmax * 20) + " 100");

    // Historique des ventes de la semaine (mémorisé jour après jour dans le navigateur)
    const historique = lireMemoire("ventes-par-jour", {});
    historique[AUJOURDHUI] = s.ventesDuJour;
    ecrireMemoire("ventes-par-jour", historique);
    dessinerSemaine(historique);
  } catch (e) {
    ["k-ventes", "k-recette", "k-cartes", "k-regles", "k-tourniquets"].forEach((id) => set(id, "—"));
  }
}

// ---------- Graphique de la semaine (barres en HTML/CSS, du lundi au vendredi) ----------
function dessinerSemaine(historique) {
  const noms = ["Lun", "Mar", "Mer", "Jeu", "Ven"];
  const lundi = new Date();
  lundi.setDate(lundi.getDate() - ((lundi.getDay() + 6) % 7));
  const valeurs = noms.map((_, i) => {
    const jour = new Date(lundi);
    jour.setDate(lundi.getDate() + i);
    return historique[dateIso(jour)] || 0;
  });

  // Échelle "ronde" : 20 par défaut, sinon le multiple de 4 supérieur au maximum
  const plus = Math.max(...valeurs);
  const echelle = Math.max(20, Math.ceil(plus / 4) * 4);

  const grille = document.getElementById("grille-y");
  grille.innerHTML = "";
  for (let i = 0; i <= 4; i++) {
    const ligne = document.createElement("div");
    ligne.style.top = (100 - i * 25) + "%";
    const graduation = document.createElement("span");
    graduation.textContent = (echelle / 4) * i;
    ligne.append(graduation);
    grille.append(ligne);
  }

  const barres = document.getElementById("barres");
  const jours = document.getElementById("jours");
  barres.innerHTML = "";
  jours.innerHTML = "";
  valeurs.forEach((valeur, i) => {
    const barre = document.createElement("div");
    barre.className = "barre";
    if (valeur > 0) {
      const nombre = document.createElement("span");
      nombre.className = "nombre";
      nombre.textContent = valeur;
      barre.append(nombre);
    }
    const colonne = document.createElement("div");
    colonne.className = "colonne";
    colonne.style.height = (100 * valeur / echelle) + "%";
    barre.append(colonne);
    barres.append(barre);

    const nom = document.createElement("span");
    nom.textContent = noms[i];
    jours.append(nom);
  });
}

// ---------- Anneau de répartition (conic-gradient) ----------
function dessinerRepartition() {
  const total = operations.creations + operations.recharges + operations.ventes;
  const pc = (n) => (total ? Math.round((100 * n) / total) : 0);
  const a = pc(operations.creations);
  const b = a + pc(operations.recharges);
  document.getElementById("donut").style.background = total
    ? "conic-gradient(var(--violet) 0 " + a + "%, #2196f3 " + a + "% " + b + "%, var(--orange) " + b + "% 100%)"
    : "#e2e8f0";
  set("d-total", total);
  set("l-creations", "Création de cartes (" + pc(operations.creations) + "%)");
  set("l-recharges", "Recharges (" + pc(operations.recharges) + "%)");
  set("l-ventes", "Tickets vendus (" + pc(operations.ventes) + "%)");
}

// ---------- Activité en direct ----------
const ICONES = {
  creation: '<svg class="ic" viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 8v8M8 12h8"/></svg>',
  recharge: '<svg class="ic" viewBox="0 0 24 24"><path d="M19 7V5a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v2"/><rect x="3" y="7" width="18" height="14" rx="3"/><path d="M15 14h3"/></svg>',
  vente: '<svg class="ic" viewBox="0 0 24 24"><path d="M3 8a2 2 0 0 0 2-2h14a2 2 0 0 0 2 2v2a2 2 0 0 0 0 4v2a2 2 0 0 0-2 2H5a2 2 0 0 0-2-2v-2a2 2 0 0 0 0-4z" transform="rotate(-35 12 12)"/></svg>',
  solde: '<svg class="ic" viewBox="0 0 24 24"><path d="M6 8a6 6 0 0 1 12 0c0 7 3 8 3 8H3s3-1 3-8"/><path d="M10 20a2 2 0 0 0 4 0"/></svg>',
  menu: '<svg class="ic" viewBox="0 0 24 24"><path d="M7 3v8a2 2 0 0 0 2 2v8M5 3v5M9 3v5M17 3c-2 0-3 2-3 5v5h3v8"/></svg>',
  info: '<svg class="ic" viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 11v5M12 8h.01"/></svg>'
};
const COULEURS = { creation: "vert", recharge: "bleu", vente: "orange", solde: "rouge", menu: "violet", info: "bleu" };

function activite(type, texte, ms) {
  const liste = document.getElementById("activite");
  const vide = liste.querySelector(".vide");
  if (vide) vide.remove();
  const ligne = document.createElement("li");
  const rond = document.createElement("span");
  rond.className = "rond " + COULEURS[type];
  rond.innerHTML = ICONES[type];          // icône fixe, aucune donnée utilisateur
  const libelle = document.createElement("span");
  libelle.className = "texte";
  libelle.textContent = texte;            // textContent : aucun HTML injecté
  const quand = document.createElement("time");
  quand.textContent = new Date(ms).toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" });
  ligne.append(rond, libelle, quand);
  liste.prepend(ligne);
  while (liste.children.length > 100) liste.lastChild.remove();
}

function nouvelleAlerte() {
  alertesNonLues++;
  const pastille = document.getElementById("nb-alertes");
  pastille.textContent = alertesNonLues;
  pastille.classList.remove("cache");
}

document.getElementById("cloche").addEventListener("click", () => {
  alertesNonLues = 0;
  document.getElementById("nb-alertes").classList.add("cache");
  document.getElementById("section-ventes").scrollIntoView();
});

document.getElementById("voir-tout").addEventListener("click", () => {
  document.getElementById("activite").classList.toggle("etendue");
});

// ---------- Navigation du menu latéral ----------
document.querySelectorAll("#navigation a").forEach((lien) => {
  lien.addEventListener("click", () => {
    document.querySelectorAll("#navigation a").forEach((l) => l.classList.remove("actif"));
    lien.classList.add("actif");
  });
});

// ---------- Formulaires (gRPC unaires et flux client) ----------
function idValide(formulaire) {
  const valeur = formulaire.elements.id.value.trim();
  if (!FORMAT_CARTE.test(valeur)) {
    throw new Error("Identifiant invalide : C majuscule suivi de 3 chiffres (ex. C001)");
  }
  return valeur;
}

function formulaire(id, action) {
  document.getElementById(id).addEventListener("submit", async (evenement) => {
    evenement.preventDefault();
    const f = evenement.target;
    const erreur = f.querySelector(".erreur");
    erreur.textContent = "";
    try {
      toast(await action(f), "succes");
      f.reset();
      statistiques();
    } catch (e) {
      erreur.textContent = e.message;
    }
  });
}

formulaire("form-creer", async (f) => {
  const c = await api("POST", "/api/cartes", { id: idValide(f), nom: f.elements.nom.value, solde: f.elements.solde.value });
  compterOperation("creations");
  activite("creation", "Carte " + c.id + " créée", Date.now());
  return "Carte " + c.id + " créée (" + dt(c.soldeMillimes) + ")";
});

formulaire("form-recharger", async (f) => {
  const montant = f.elements.montant.value;
  const c = await api("POST", "/api/recharge", { id: idValide(f), montant: montant });
  compterOperation("recharges");
  activite("recharge", "Recharge de " + montant + " DT sur " + c.id, Date.now());
  return "Carte " + c.id + " rechargée : nouveau solde " + dt(c.soldeMillimes);
});

formulaire("form-menu", async (f) => (await api("POST", "/api/menu", { menu: f.elements.menu.value })).message);

formulaire("form-lmax", async (f) => (await api("POST", "/api/lmax", { lmax: f.elements.lmax.value })).message);

formulaire("form-import", async (f) => {
  const fichier = f.elements.fichier.files[0];
  if (!fichier) throw new Error("Choisissez un fichier CSV");
  const bilan = await api("POST", "/api/import", await fichier.text(), true);
  const liste = document.getElementById("bilan");
  liste.innerHTML = "";
  bilan.erreurs.forEach((message) => {
    const ligne = document.createElement("li");
    ligne.textContent = "• " + message;
    liste.append(ligne);
  });
  compterOperation("creations", bilan.crees);
  activite("creation", "Import CSV : " + bilan.crees + " créée(s), " + bilan.refuses + " refusée(s)", Date.now());
  return bilan.crees + " carte(s) créée(s), " + bilan.refuses + " refusée(s)";
});

// ---------- Flux en direct (gRPC SuivreVentes relayé en SSE) ----------
const flux = new EventSource("/api/evenements");
flux.onerror = () => etat(false, "Portail injoignable");

flux.addEventListener("etat", (ev) => {
  const d = JSON.parse(ev.data);
  etat(d.suiviActif, d.suiviActif ? "Serveur central connecté" : "Serveur central indisponible");
});

flux.addEventListener("evenement", (ev) => {
  const e = JSON.parse(ev.data);
  etat(true, "Serveur central connecté");
  if (e.type === "VENTE") {
    compterOperation("ventes");
    activite("vente", "Vente de 1 ticket (" + e.idCarte + ")", e.horodatageMs);
  } else if (e.type === "SOLDE_FAIBLE") {
    activite("solde", "Solde faible : " + e.idCarte + " (" + dt(e.soldeMillimes) + ")", e.horodatageMs);
    toast("Solde faible : " + e.idCarte, "alerte");
    nouvelleAlerte();
  } else if (e.type === "MENU_PUBLIE") {
    activite("menu", "Menu publié", e.horodatageMs);
  } else if (!e.message.includes("Suivi en direct activé")) {
    activite("info", e.message, e.horodatageMs);
    if (e.message.includes("déconnecté")) nouvelleAlerte();
  }
  statistiques();
});

// ---------- Démarrage ----------
api("GET", "/api/etat").then((d) => etat(d.suiviActif, d.suiviActif ? "Serveur central connecté" : "Connexion au serveur…"));
dessinerRepartition();
statistiques();
setInterval(statistiques, 10000);