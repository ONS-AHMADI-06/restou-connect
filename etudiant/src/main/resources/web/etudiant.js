// Logique de l'espace étudiant (portail = client RMI du serveur central).
let carte = null;            // identifiant de la carte connectée
let infoCarte = null;        // dernier CarteDTO reçu
let infos = null;            // prix, seuil, Lmax (fournis par le portail)
let menuDuJour = "Menu pas encore publié";
let flux = null;             // connexion SSE (notifications en direct)
let derniereRequete = null;  // requestId du dernier achat (démo du rejeu)
let quantite = 1;
let nonLues = 0;
const notifications = [];

// ---------- Démarrage et accès à la carte ----------
async function demarrer() {
  infos = await api("GET", "/api/infos");
  const memorisee = sessionStorage.getItem("carte");
  if (memorisee) {
    try { await connecter(memorisee); } catch (e) { sessionStorage.removeItem("carte"); }
  }
}

document.getElementById("form-connexion").addEventListener("submit", async (evenement) => {
  evenement.preventDefault();
  const saisie = document.getElementById("champ-carte").value.trim();
  const erreur = document.getElementById("erreur-connexion");
  erreur.textContent = "";
  // Contrôle de saisie côté navigateur (le portail et le serveur contrôlent aussi)
  if (!FORMAT_CARTE.test(saisie)) {
    erreur.textContent = "Format invalide : " + infos.format;
    return;
  }
  try {
    await connecter(saisie);
  } catch (e) {
    erreur.textContent = e.message;
  }
});

// Tuiles de la page d'accès : on invite à saisir la carte d'abord
document.querySelectorAll(".tuile-acces").forEach((tuile) => {
  tuile.addEventListener("click", () => {
    document.getElementById("erreur-connexion").textContent =
      "Saisissez d'abord votre carte (ex. C001) pour " + tuile.dataset.astuce + ".";
    document.getElementById("champ-carte").focus();
  });
});

async function connecter(id) {
  const c = await api("POST", "/api/connexion", { carte: id });
  carte = c.id;
  sessionStorage.setItem("carte", carte);
  document.getElementById("vue-connexion").classList.add("cache");
  document.getElementById("vue-tableau").classList.remove("cache");
  afficherCarte(c);
  chargerMenu();
  ouvrirFlux();
  afficherActivite();
  dessinerGraphique();
}

// ---------- Affichage de la carte (CarteDTO) ----------
function afficherCarte(c) {
  infoCarte = c;
  const prenom = c.nom.split(" ")[0];
  set("p-nom", c.nom);
  set("p-id", c.id);
  set("b-prenom", prenom);
  set("i-solde", dt(c.soldeMillimes));
  set("i-tickets", c.ticketsDisponibles);        // tickets achetés, pas encore passés au tourniquet
  set("i-lmax", infos.lmax);
  set("i-repas", Math.floor(c.soldeMillimes / infos.prixMillimes));  // repas encore payables avec le solde
  majQuantite();
}

async function rafraichir() {
  try {
    afficherCarte(await api("GET", "/api/carte?id=" + encodeURIComponent(carte)));
  } catch (e) {
    toast(e.message, "alerte");
  }
}

async function chargerMenu() {
  try {
    afficherMenu((await api("GET", "/api/menu")).menu);
  } catch (e) {
    set("i-menu", "Indisponible");
  }
}

// "Déjeuner : salade, couscous" -> indicateur "Déjeuner", texte complet dans la fenêtre
function afficherMenu(menu) {
  menuDuJour = menu;
  const deuxPoints = menu.indexOf(":");
  set("i-menu", deuxPoints > 0 && deuxPoints < 20 ? menu.slice(0, deuxPoints).trim() : menu);
  document.getElementById("i-menu").title = menu;
}

// ---------- Commande : quantité + achat (un requestId UNIQUE par ticket) ----------
function restants() {
  return infoCarte ? Math.max(0, infos.lmax - infoCarte.ticketsAchetesAujourdhui) : 1;
}
function majQuantite() {
  const affichage = document.getElementById("quantite");
  if (!affichage) return;                     // fenêtre de commande fermée
  quantite = Math.max(1, Math.min(quantite, Math.max(1, restants())));
  affichage.textContent = quantite;
  document.getElementById("moins").disabled = quantite <= 1;
  document.getElementById("plus").disabled = quantite >= restants();
  set("c-lmax", infos.lmax);
}

function brancherCommande() {
  set("c-prix", dt(infos.prixMillimes));
  quantite = 1;
  majQuantite();
  document.getElementById("btn-rejeu").disabled = derniereRequete === null;
  document.getElementById("moins").addEventListener("click", () => { quantite--; majQuantite(); });
  document.getElementById("plus").addEventListener("click", () => { quantite++; majQuantite(); });

  document.getElementById("btn-achat").addEventListener("click", async () => {
    const bouton = document.getElementById("btn-achat");
    bouton.disabled = true;
    for (let i = 0; i < quantite; i++) {
      const ok = await acheter(crypto.randomUUID(), false);
      if (!ok) break;   // refus (limite, solde...) : on arrête
    }
    bouton.disabled = false;
    quantite = 1;
    await rafraichir();
  });

  // Rejeu : MÊME requestId -> le serveur renvoie la réponse mémorisée, sans nouveau débit
  document.getElementById("btn-rejeu").addEventListener("click", async () => {
    await acheter(derniereRequete, true);
    await rafraichir();
  });
}

async function acheter(requestId, rejeu) {
  const erreur = document.getElementById("erreur-achat");
  const recu = document.getElementById("recu");
  erreur.classList.add("cache");
  derniereRequete = requestId;
  document.getElementById("btn-rejeu").disabled = false;
  try {
    const r = await api("POST", "/api/achat", { carte: carte, requestId: requestId });
    infos.lmax = r.lmax;
    recu.classList.remove("cache");
    recu.textContent = (rejeu ? "Rejeu : même réponse, aucun nouveau débit. " : "Ticket acheté. ")
      + "Ticket " + r.ticketsAchetesAujourdhui + "/" + r.lmax
      + " · solde " + dt(r.nouveauSoldeMillimes)
      + " · requête " + r.requestId.slice(0, 8)
      + " · " + new Date(r.horodatage).toLocaleTimeString("fr-FR");
    if (!rejeu) {
      memoriserAchat(r);
      ajouterActivite("achat", "Commande passée – Ticket " + r.ticketsAchetesAujourdhui + "/" + r.lmax);
      dessinerGraphique();
    }
    return true;
  } catch (e) {
    erreur.textContent = e.message;
    erreur.classList.remove("cache");
    return false;
  }
}

// ---------- Mémoire locale : achats et activité ----------
function lire(cle) {
  try { return JSON.parse(localStorage.getItem(cle + "-" + carte)) || []; } catch (e) { return []; }
}
function ecrire(cle, liste) {
  try { localStorage.setItem(cle + "-" + carte, JSON.stringify(liste.slice(0, 200))); } catch (e) { /* stockage indisponible */ }
}
function memoriserAchat(r) {
  const liste = lire("historique");
  liste.unshift({ quand: r.horodatage, numero: r.ticketsAchetesAujourdhui + "/" + r.lmax, solde: r.nouveauSoldeMillimes, requete: r.requestId.slice(0, 8) });
  ecrire("historique", liste);
}
function ajouterActivite(type, texte) {
  const liste = lire("activite");
  liste.unshift({ type: type, texte: texte, quand: Date.now() });
  ecrire("activite", liste);
  afficherActivite();
}

// ---------- Mon activité récente (3 dernières lignes) ----------
const ICONES_ACTIVITE = {
  achat: '<svg class="ic" viewBox="0 0 24 24"><circle cx="9" cy="20" r="1.5"/><circle cx="18" cy="20" r="1.5"/><path d="M2 3h3l2.5 12h12L22 7H6.2"/></svg>',
  solde: '<svg class="ic" viewBox="0 0 24 24"><rect x="2" y="6" width="20" height="12" rx="4"/><path d="M6 12h.01M14 12h4"/></svg>',
  menu: '<svg class="ic" viewBox="0 0 24 24"><path d="M7 3v8a2 2 0 0 0 2 2v8M5 3v5M9 3v5M17 3c-2 0-3 2-3 5v5h3v8"/></svg>'
};
function quandLisible(ms) {
  const d = new Date(ms);
  const heure = d.toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" });
  const aujourdhui = new Date();
  const hier = new Date(Date.now() - 86400000);
  if (d.toDateString() === aujourdhui.toDateString()) return "Aujourd'hui – " + heure;
  if (d.toDateString() === hier.toDateString()) return "Hier – " + heure;
  return d.toLocaleDateString("fr-FR") + " – " + heure;
}
function afficherActivite() {
  const ul = document.getElementById("activite");
  const liste = lire("activite").slice(0, 3);
  ul.innerHTML = "";
  if (!liste.length) {
    const li = document.createElement("li");
    li.className = "vide";
    li.textContent = "Aucune activité pour le moment : passez votre première commande !";
    ul.append(li);
    return;
  }
  liste.forEach((a) => {
    const li = document.createElement("li");
    const icone = document.createElement("span");
    icone.innerHTML = ICONES_ACTIVITE[a.type] || ICONES_ACTIVITE.achat;   // icône fixe
    const quoi = document.createElement("span");
    quoi.className = "quoi";
    quoi.textContent = a.texte;
    const quand = document.createElement("time");
    quand.textContent = quandLisible(a.quand);
    const coche = document.createElement("span");
    coche.className = "coche" + (a.type === "solde" ? " alerte" : a.type === "menu" ? " info" : "");
    coche.textContent = a.type === "solde" ? "!" : "✓";
    li.append(icone, quoi, quand, coche);
    ul.append(li);
  });
}

// ---------- Mes statistiques : commandes par jour sur le mois en cours ----------
function dessinerGraphique() {
  const svg = document.getElementById("graphique");
  const maintenant = new Date();
  const nbJours = new Date(maintenant.getFullYear(), maintenant.getMonth() + 1, 0).getDate();
  const parJour = new Array(nbJours).fill(0);
  lire("historique").forEach((a) => {
    const d = new Date(a.quand);
    if (d.getMonth() === maintenant.getMonth() && d.getFullYear() === maintenant.getFullYear()) parJour[d.getDate() - 1]++;
  });
  // Courbe cumulée jusqu'à aujourd'hui : nombre total de commandes depuis le 1er du mois
  const aujourdhui = maintenant.getDate();
  const cumul = [];
  parJour.slice(0, aujourdhui).forEach((v, i) => cumul.push((i ? cumul[i - 1] : 0) + v));
  const total = cumul[cumul.length - 1];
  const max = Math.max(3, total);
  const L = 460, H = 170, haut = 34, bas = 140, gauche = 10, droite = 450;
  const x = (i) => gauche + (droite - gauche) * i / (nbJours - 1);
  const y = (v) => bas - (bas - haut) * v / max;
  const pts = cumul.map((v, i) => [x(i), y(v)]);
  // Courbe lissée (Catmull-Rom -> Bézier)
  let d = "M" + pts[0][0] + " " + pts[0][1];
  for (let i = 0; i < pts.length - 1; i++) {
    const p0 = pts[Math.max(0, i - 1)], p1 = pts[i], p2 = pts[i + 1], p3 = pts[Math.min(pts.length - 1, i + 2)];
    d += " C" + (p1[0] + (p2[0] - p0[0]) / 6) + " " + (p1[1] + (p2[1] - p0[1]) / 6) + ","
      + (p2[0] - (p3[0] - p1[0]) / 6) + " " + (p2[1] - (p3[1] - p1[1]) / 6) + "," + p2[0] + " " + p2[1];
  }
  const bulleX = Math.min(Math.max(x(aujourdhui - 1), 60), 400);
  const mois = maintenant.toLocaleDateString("fr-FR", { month: "short" }).replace(".", "");
  const reperes = [1, 7, 14, 21, nbJours];
  let contenu = '<defs><linearGradient id="aire" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#7c3aed" stop-opacity=".28"/><stop offset="1" stop-color="#7c3aed" stop-opacity="0"/></linearGradient></defs>';
  reperes.forEach((j) => { contenu += '<line x1="' + x(j - 1) + '" y1="' + haut + '" x2="' + x(j - 1) + '" y2="' + bas + '" stroke="#ece9fb"/>'; });
  contenu += '<path d="' + d + " L" + x(aujourdhui - 1) + " " + bas + " L" + gauche + " " + bas + 'Z" fill="url(#aire)"/>';
  contenu += '<path d="' + d + '" fill="none" stroke="#7c3aed" stroke-width="3.5" stroke-linecap="round"/>';
  pts.forEach((p, i) => {
    if (parJour[i] > 0 || reperes.includes(i + 1) || i === aujourdhui - 1) contenu += '<circle cx="' + p[0] + '" cy="' + p[1] + '" r="5" fill="#7c3aed" stroke="#fff" stroke-width="2"/>';
  });
  contenu +=  '<line x1="' + x(aujourdhui - 1) + '" y1="26" x2="' + x(aujourdhui - 1) + '" y2="' + y(total) + '" stroke="#1e1b4b" stroke-dasharray="3 3"/>' + '<rect x="' + (bulleX - 55) + '" y="0" width="110" height="26" rx="8" fill="#1e1b4b"/>'
    + '<text x="' + bulleX + '" y="18" text-anchor="middle" fill="#fff" font-size="13" font-family="Segoe UI">' + total + " commande" + (total > 1 ? "s" : "") + "</text>";
  reperes.forEach((j) => {
    contenu += '<text x="' + x(j - 1) + '" y="' + (H - 4) + '" text-anchor="middle" fill="#1e1b4b" font-size="13" font-family="Segoe UI">' + j + " " + mois + "</text>";
  });
  svg.setAttribute("viewBox", "0 0 " + L + " " + H);
  svg.innerHTML = contenu;     // uniquement des nombres calculés ici, aucune donnée saisie
}

// ---------- Notifications en direct (rappels RMI relayés en SSE) ----------
function notifier(type, texte) {
  notifications.unshift({ type: type, texte: texte, quand: Date.now() });
  nonLues++;
  ["nb-notifs", "nb-notifs-2"].forEach((id) => {
    const p = document.getElementById(id);
    p.textContent = nonLues;
    p.classList.remove("cache");
  });
}
function toutLu() {
  nonLues = 0;
  ["nb-notifs", "nb-notifs-2"].forEach((id) => document.getElementById(id).classList.add("cache"));
}
document.getElementById("cloche").addEventListener("click", () => ouvrirFenetre("notifications"));

function ouvrirFlux() {
  if (flux) flux.close();
  flux = new EventSource("/api/evenements?carte=" + encodeURIComponent(carte));
  flux.onopen = () => etat(true, "");
  flux.onerror = () => etat(false, "");

  flux.addEventListener("menu", (ev) => {
    const d = JSON.parse(ev.data);
    afficherMenu(d.menu);
    notifier("menu", "Menu publié : " + d.menu);
    ajouterActivite("menu", "Menu du jour publié");
  });

  flux.addEventListener("solde-faible", (ev) => {
    const d = JSON.parse(ev.data);
    afficherCarte(d.carte);
    notifier("solde", "Solde faible : " + dt(d.carte.soldeMillimes) + ". Rechargez au guichet.");
    ajouterActivite("solde", "Solde faible – " + dt(d.carte.soldeMillimes));
    toast("Solde faible : " + dt(d.carte.soldeMillimes), "alerte");
  });
}

// ---------- Fenêtres ----------
function paragraphe(parent, cle, valeur) {
  const p = document.createElement("p");
  const b = document.createElement("strong");
  b.textContent = cle + " : ";
  p.append(b, document.createTextNode(valeur));
  parent.append(p);
}

function ouvrirFenetre(type) {
  const titre = document.getElementById("fenetre-titre");
  const contenu = document.getElementById("fenetre-contenu");
  contenu.innerHTML = "";

  if (type === "menu") {
    titre.textContent = "Menu du jour";
    const bloc = document.createElement("div");
    bloc.className = "menu-grand";
    bloc.textContent = menuDuJour;
    const bouton = document.createElement("button");
    bouton.className = "bouton-principal";
    bouton.style.marginTop = "18px";
    bouton.textContent = "Commander un ticket";
    bouton.addEventListener("click", () => ouvrirFenetre("commander"));
    contenu.append(bloc, bouton);
  } else if (type === "commander") {
    titre.textContent = "Commander des tickets";
    contenu.append(document.getElementById("modele-commande").content.cloneNode(true));
    brancherCommande();
  } else if (type === "historique") {
    titre.textContent = "Historique de mes repas";
    const liste = lire("historique");
    if (!liste.length) {
      contenu.textContent = "Aucun achat effectué depuis ce navigateur.";
    } else {
      const table = document.createElement("table");
      table.innerHTML = "<tr><th>Date</th><th>Ticket</th><th>Solde après</th><th>Requête</th></tr>";
      liste.forEach((a) => {
        const tr = document.createElement("tr");
        [new Date(a.quand).toLocaleString("fr-FR"), a.numero, dt(a.solde), a.requete].forEach((v) => {
          const td = document.createElement("td");
          td.textContent = v;
          tr.append(td);
        });
        table.append(tr);
      });
      contenu.append(table);
    }
  } else if (type === "recharge") {
    titre.textContent = "Recharger ma carte";
    const p = document.createElement("p");
    p.textContent = "La recharge se fait au guichet du restaurant universitaire : présentez votre carte "
      + carte + " à l'agent, qui crédite le montant depuis l'espace gestionnaire. "
      + "Le nouveau solde s'affiche ici dès que vous actualisez.";
    const bouton = document.createElement("button");
    bouton.className = "bouton-principal";
    bouton.textContent = "Actualiser mon solde";
    bouton.addEventListener("click", async () => { await rafraichir(); toast("Solde : " + dt(infoCarte.soldeMillimes), "succes"); });
    contenu.append(p, bouton);
  } else if (type === "notifications") {
    titre.textContent = "Notifications";
    toutLu();
    if (!notifications.length) {
      contenu.textContent = "Aucune notification pour le moment.";
    } else {
      const ul = document.createElement("ul");
      ul.className = "notif-liste";
      notifications.forEach((n) => {
        const li = document.createElement("li");
        const texte = document.createElement("span");
        texte.textContent = (n.type === "solde" ? "⚠️ " : "🍽️ ") + n.texte;
        const quand = document.createElement("time");
        quand.textContent = new Date(n.quand).toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" });
        li.append(texte, quand);
        ul.append(li);
      });
      contenu.append(ul);
    }
  } else if (type === "parametres") {
    titre.textContent = "Paramètres";
    paragraphe(contenu, "Carte connectée", carte);
    paragraphe(contenu, "Notifications en direct", document.getElementById("etat").classList.contains("ok") ? "actives" : "déconnectées");
    paragraphe(contenu, "Seuil d'alerte solde faible", dt(infos.seuilMillimes));
    const sortir = document.createElement("button");
    sortir.className = "bouton-principal";
    sortir.textContent = "Changer de carte";
    sortir.addEventListener("click", deconnecter);
    contenu.append(sortir);
  } else {
    titre.textContent = "Mon profil";
    [["Carte", infoCarte.id], ["Titulaire", infoCarte.nom], ["Solde", dt(infoCarte.soldeMillimes)],
     ["Tickets achetés aujourd'hui", infoCarte.ticketsAchetesAujourdhui + " / " + infos.lmax],
     ["Tickets à utiliser au tourniquet", infoCarte.ticketsDisponibles],
     ["Seuil d'alerte", dt(infos.seuilMillimes)]].forEach(([k, v]) => paragraphe(contenu, k, v));
    const sortir = document.createElement("button");
    sortir.className = "bouton-principal";
    sortir.textContent = "Changer de carte";
    sortir.addEventListener("click", deconnecter);
    contenu.append(sortir);
  }
  document.getElementById("fenetre").classList.remove("cache");
}

// Menu latéral : l'entrée cliquée devient active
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
document.querySelector('[data-action="dashboard"]').addEventListener("click", (ev) => {
  ev.preventDefault();
  activer(ev.currentTarget);
  window.scrollTo({ top: 0, behavior: "smooth" });
});

function fermerFenetre() {
  document.getElementById("fenetre").classList.add("cache");
  document.getElementById("fenetre-contenu").innerHTML = "";
  activer(document.querySelector('[data-action="dashboard"]'));
}
document.getElementById("fermer").addEventListener("click", fermerFenetre);
document.getElementById("fenetre").addEventListener("click", (ev) => {
  if (ev.target.id === "fenetre") fermerFenetre();
});
document.addEventListener("keydown", (ev) => { if (ev.key === "Escape") fermerFenetre(); });

function deconnecter() {
  sessionStorage.removeItem("carte");
  if (flux) flux.close();
  carte = null;
  fermerFenetre();
  document.getElementById("vue-tableau").classList.add("cache");
  document.getElementById("vue-connexion").classList.remove("cache");
}

demarrer();
