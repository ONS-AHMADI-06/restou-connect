// Fonctions partagées par les deux sites.

// Même règle que IdentifiantCarte.java : C majuscule + 3 chiffres, C000 interdit
const FORMAT_CARTE = /^C(?!000)\d{3}$/;

// 3400 millimes -> "3,400 DT"
function dt(millimes) {
  const signe = millimes < 0 ? "-" : "";
  const absolu = Math.abs(millimes);
  return signe + Math.floor(absolu / 1000) + "," + String(absolu % 1000).padStart(3, "0") + " DT";
}

// Appel d'une route /api du portail ; lève une erreur lisible si le statut HTTP n'est pas 2xx
async function api(methode, url, corps, texteBrut) {
  const options = { method: methode, headers: {} };
  if (corps !== undefined) {
    if (texteBrut) {
      options.body = corps;
      options.headers["Content-Type"] = "text/plain; charset=utf-8";
    } else {
      options.body = JSON.stringify(corps);
      options.headers["Content-Type"] = "application/json";
    }
  }
  const reponse = await fetch(url, options);
  const donnees = await reponse.json().catch(() => ({}));
  if (!reponse.ok) {
    throw new Error(donnees.erreur || "Erreur " + reponse.status);
  }
  return donnees;
}

function set(id, valeur) {
  document.getElementById(id).textContent = valeur;
}

function heure(ms) {
  return new Date(ms).toLocaleTimeString("fr-FR");
}

function toast(texte, type) {
  const element = document.createElement("div");
  element.className = "toast " + (type || "");
  element.textContent = texte;
  document.getElementById("toasts").appendChild(element);
  setTimeout(() => element.remove(), 6000);
}

function etat(ok, texte) {
  const element = document.getElementById("etat");
  element.className = "etat " + (ok ? "ok" : "ko");
  element.textContent = texte;
}

// Ajoute une ligne en haut d'une liste (textContent : aucun HTML injecté)
function ajouterLigne(idListe, classe, libelle, texte) {
  const liste = document.getElementById(idListe);
  const vide = liste.querySelector(".vide");
  if (vide) vide.remove();
  const ligne = document.createElement("li");
  const badge = document.createElement("span");
  badge.className = "badge " + classe;
  badge.textContent = libelle;
  ligne.append(badge, document.createTextNode(texte));
  liste.prepend(ligne);
  while (liste.children.length > 50) liste.lastChild.remove();
}