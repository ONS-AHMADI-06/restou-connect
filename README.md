<div align="center">

# 🍽️ RestoU Connect

**A distributed system for a connected university restaurant**

*FST Sidi Bouzid · Distributed Applications course · 2026–2027*

![Java](https://img.shields.io/badge/Java-21-orange?logo=openjdk&logoColor=white)
![Maven](https://img.shields.io/badge/Maven-multi--module-C71A36?logo=apachemaven&logoColor=white)
![gRPC](https://img.shields.io/badge/gRPC-streaming-244c5a?logo=google&logoColor=white)
![RMI](https://img.shields.io/badge/Java%20RMI-callbacks-6a2bd8)
![TCP](https://img.shields.io/badge/TCP-binary%20protocol-16a34a)
![UDP](https://img.shields.io/badge/UDP-multicast-2563eb)

</div>

---

## 📌 Overview

**RestoU Connect** digitalizes the university restaurant: students buy meal tickets with their card, turnstiles check every entry, and the restaurant manager supervises sales in real time.

The project implements **variant V2** of the assignment: three actors, each talking to a **single central server** with the protocol best suited to its needs.

| Actor | Role | Technology |
|---|---|---|
| 🧑‍💼 **Manager** | Creates and tops up cards, publishes the menu, changes `Lmax`, imports cards, watches live sales | **gRPC** (unary + server streaming + client streaming) |
| 🎓 **Student** | Checks balance, buys tickets, receives notifications | **Java RMI** with **callbacks** |
| 🚪 **Turnstile** | Checks the card at the entrance and opens the gate | **Binary TCP** protocol + **UDP multicast** discovery |

All business rules live in **one class** (`ServiceCartes`), so they apply identically whatever the client.

---

## 🖼️ Screenshots

| Manager portal | Turnstile kiosk |
|---|---|
| ![Manager](docs/images/gestionnaire.jpg) | ![Turnstile](docs/images/borne.jpg) |

| Student login | Student dashboard |
|---|---|
| ![Student login](docs/images/etudiant-connexion.jpg) | ![Student dashboard](docs/images/etudiant-tableau.jpg) |

---

## 🏗️ Architecture

![Architecture](docs/images/architecture.png)

<details>
<summary><b>Detailed architecture (portals, ports, classes)</b></summary>

![Detailed architecture](docs/images/architecture-detaillee.png)

</details>

### How the pieces talk

| Link | Protocol | Port (n = 2) | Purpose |
|---|---|---|---|
| Browser ↔ portal | HTTP/JSON + SSE | 8080 / 8081 / 8082 | Web interfaces with live updates |
| Manager portal ↔ server | gRPC | 20023 | `Statistiques`, `SuivreVentes` (stream), `ImporterCartes` (stream) |
| Student portal ↔ server | RMI | 20022 | Buy / consult → `CarteDTO`; server → student callbacks |
| Turnstile ↔ server | Binary TCP | 20020 | `BONJOUR`, `PASSAGE` → `OK` / `ERR` |
| Server → turnstiles | UDP multicast `230.0.0.1` | 20021 | Announce `RESTOU;<address>;<tcpPort>` every 2 s |

> Browsers never reach the central server directly: each **portal** is a real gRPC, RMI or TCP client.

### Binary TCP frame

```
┌──────────────────┬───────────────┬─────────────────────────┐
│ int length (4 B) │ byte type (1) │ UTF-8 data (length - 1)  │
└──────────────────┴───────────────┴─────────────────────────┘
Types: BONJOUR 0x01 · PASSAGE 0x02 · OK 0x10 · ERR 0x11   (max 1024 bytes)
```

The server reads exactly `length` bytes (`readFully`), rejects oversized frames and closes the connection on an invalid length.

---

## ⚙️ Business rules

| Rule | Implementation |
|---|---|
| Card format `C001`–`C999` (uppercase `C` + 3 digits) | `IdentifiantCarte`, checked in the browser, the portal **and** the server |
| At most **`Lmax`** tickets per card per day (`Lmax = 1 + n mod 3`) | `ServiceCartes`, changeable live by the manager |
| No purchase without sufficient balance | `SoldeInsuffisantException` + "low balance" callback |
| One ticket consumed per turnstile passage | `PASSAGE` → `OK` or `ERR SANS_TICKET` |
| **No double charge** when a request is resent | Every purchase carries a `requestId`; the server caches the response (errors included) |
| Correct under concurrency | Per-card `synchronized` lock + `ConcurrentHashMap` |
| Data survives a restart | Atomic JSON save (`.tmp` + `ATOMIC_MOVE`) |
| Amounts never lose precision | Stored as **millimes** (`long`) |

---

## 📁 Project structure

```
restou-connect/
├── pom.xml               # parent POM (Java 21, gRPC, protobuf, Jackson, shade)
├── config.properties     # group number n, price, ports, multicast address
├── cartes.csv            # sample file for bulk import
├── commun/               # shared: DTOs, exceptions, TCP codec, RMI interfaces, restou.proto, web server
├── serveur/              # central server: business core, storage, TCP, UDP, RMI, gRPC
├── gestionnaire/         # manager: gRPC client + web portal (8081)
├── etudiant/             # student: RMI client + web portal (8080)
└── tourniquet/           # turnstile: UDP discovery + TCP client + web kiosk (8082) + D2/D4 tests
```

![Classes](docs/images/classes.png)

---

## 🚀 Getting started

### Prerequisites

- **Java 21** (virtual threads)
- **Maven 3.9+**

### Build

```powershell
mvn -q clean install
```

### Run (one terminal each, in this order)

```powershell
# 1. Central server (start first)
java -jar serveur\target\serveur.jar

# 2. Manager portal → http://localhost:8081
java -cp gestionnaire\target\gestionnaire.jar tn.fstsbz.restou.gestionnaire.PortailGestionnaire

# 3. Student portal → http://localhost:8080
java -cp etudiant\target\etudiant.jar tn.fstsbz.restou.etudiant.PortailEtudiant

# 4. Turnstile kiosk T2 → http://localhost:8082
java -cp tourniquet\target\tourniquet.jar tn.fstsbz.restou.tourniquet.PortailTourniquet
```

Optional: a console turnstile **T1** can run alongside the web kiosk:

```powershell
java -jar tourniquet\target\tourniquet.jar
```

### Configuration

`config.properties` drives everything from the group number `n`:

| Value | Formula | For n = 2 |
|---|---|---|
| `Lmax` (tickets/day) | `1 + (n mod 3)` | 3 |
| Low-balance threshold | `(1 + (n mod 4)) × 1000` millimes | 3.000 DT |
| Ports | `20000 + 10n` … `+3` | 20020 – 20023 |

### Demo scenario

1. **Manager**: create card `C010`, top it up, publish the menu → the student is notified instantly (RMI callback).
2. **Student**: log in with `C010`, buy 2 tickets → the manager sees the sales live (gRPC stream).
3. **Turnstile**: present `C010` twice → gate opens; a third time → *access denied, no ticket left*.
4. Type `c010` (lowercase) → rejected before sending; `C999` → *unknown card*.
5. Stop the turnstile → the manager shows *T2 disconnected*; restart it → it reconnects on its own.

---

## 🧪 Challenges D2 & D4

![Challenges D2 and D4](docs/images/defis-d2-d4.png)

### D2 — Fault tolerance (exponential retries + idempotency)

```powershell
java -cp tourniquet\target\tourniquet.jar tn.fstsbz.restou.tourniquet.TestRepriseD2 C202
```

- **Part A** — the same request is resent 25 times (20 concurrently + 5 sequentially): identical responses, **charged once**.
- **Part B** — the student portal is stopped mid-purchase: the client retries with exponential backoff (250 ms → 8 s, with jitter) and the **same `requestId`**, then succeeds **once** when the service is back.

### D4 — Load and concurrency test

```powershell
java -cp tourniquet\target\tourniquet.jar tn.fstsbz.restou.tourniquet.TestChargeD4 C201
```

Measured results:

| Phase | Load | Result |
|---|---|---|
| 1 · TCP throughput | 50 turnstiles × 200 passages | **10,000 / 10,000** responses · **2,403 frames/s** · p95 = 27 ms |
| 2 · Concurrent purchases (RMI) | 100 simultaneous purchases on one card | **3 accepted** (= `Lmax`), 97 refused · balance exact to the millime |
| 3 · Concurrent passages (TCP) | 50 turnstiles, same card, same instant | **3 allowed** (= tickets), 47 `SANS_TICKET` · no ticket used twice |

---

## 🛡️ Robustness

- Explicit errors, never a hang: gRPC deadlines, RMI response timeout, TCP socket timeout.
- Automatic reconnection of the turnstile kiosk and of the manager's live stream (every 3 s).
- Dead RMI observers are removed; callbacks run asynchronously on virtual threads.
- Proper gRPC status codes: `NOT_FOUND`, `INVALID_ARGUMENT`, `FAILED_PRECONDITION`.
- Graceful shutdown hook on the server.

---

## 🔭 Roadmap

- AI assistant (OpenAI API) to guide students — API key read from the `OPENAI_API_KEY` environment variable, never committed
- TLS encryption and turnstile authentication
- Database storage and Docker deployment

---

## 👥 Authors

- **Ons Ahmadi** — [@ONS-AHMADI-06](https://github.com/ONS-AHMADI-06)
- *Binôme — to be completed*

Supervised by **Dr. Yassine Saoudi** · LSI3 · Faculty of Sciences and Techniques of Sidi Bouzid (FST-SBZ)

<div align="center">

*Academic project — Distributed Applications, 2026–2027*

</div>
