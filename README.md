# Juego del bien público

Simulación multiagente (Java 21 + Maven + Apache Pekko Typed) de un **juego de bienes públicos**.

## Reglas

- Varios jugadores reciben `monedasIniciales` (por defecto 100) al comienzo.
- Hay un bote central.
- Cada turno cada jugador aporta `min(aportePorTurno, monedas)` **o** 0, según su tipo.
- El bote se multiplica por `multiplicador` (por defecto 2.0) y se reparte a partes iguales.
- Tras `turnos` rondas, cada jugador se queda con su saldo final.
- Colaborar en un turno ≡ aporte &gt; 0.
- Un jugador con 0 monedas **permanece** en la partida (sigue enviando aporte 0).

### Tipos de jugadores

| Tipo | Comportamiento |
|------|----------------|
| **Pícaro** | No colabora nunca. |
| **Santo** | Colabora siempre. |
| **Justiciero** | Colabora en el turno 0; después, si y solo si **todos** colaboraron en el turno anterior. |

### `GameConfig`

| Campo | Default | Descripción |
|-------|---------|-------------|
| `jugadores` | — | Número de participantes |
| `turnos` | — | Rondas |
| `monedasIniciales` | `100` | Dotación inicial |
| `multiplicador` | `2.0` | Factor del bote |
| `aportePorTurno` | `1` | Aporte fijo si colabora |
| `retardoTurno` | `Duration.ZERO` | Si &gt; 0, `scheduleOnce`; si no, envío inmediato (sin `Thread.sleep`) |

## Objetivo del experimento

Comprobar la distribución de ganancias según la composición de tipos (pícaro / santo / justiciero), y cuán dispuesta está la gente a contribuir a un bien compartido por igual (hayan contribuido o no).

Parámetros de la simulación completa: **10 jugadores, 100 turnos, 100 monedas** → **66 composiciones** (`p+s+j=10`).

### Tabla seleccionada (10p / 100t / 100 monedas)

| Picaros | Santos | Justicieros | avgPicaro | avgSanto | avgJusticiero | totalWealth | bienestar% |
|--------:|-------:|------------:|----------:|---------:|--------------:|------------:|-----------:|
| 10 | 0 | 0 | 100.00 | — | — | 1000.00 | 0.00 |
| 0 | 10 | 0 | — | 200.00 | — | 2000.00 | 100.00 |
| 0 | 0 | 10 | — | — | 200.00 | 2000.00 | 100.00 |
| 1 | 9 | 0 | 280.00 | 180.00 | — | 1900.00 | 90.00 |
| 5 | 5 | 0 | 200.00 | 100.00 | — | 1500.00 | 50.00 |
| 1 | 0 | 9 | 101.80 | — | 100.80 | 1009.00 | 0.90 |
| 3 | 4 | 3 | 180.60 | 80.60 | 179.60 | 1403.00 | 40.30 |
| 0 | 5 | 5 | — | 200.00 | 200.00 | 2000.00 | 100.00 |

`bienestar_vs_inicial_pct = (total − inicial_total) / inicial_total × 100`. Tipos ausentes se muestran como `—` (celda vacía en el CSV).

## Build y ejecución

```bash
mvn -q test
mvn -q exec:java          # Simulacion → results/resultados.csv
mvn -q exec:java -Dexec.mainClass=dev.freireservices.social_altruism.trust.TrustSweep
                          # → results/trust_grid.csv + trust_grid.json
```

Demo corta (1 de cada tipo, 10 turnos):

```bash
mvn -q exec:java -Dexec.mainClass=dev.freireservices.social_altruism.chat.PotQuickStart
```

(o invocar `PotQuickStart.main` / `TrustSweep.main` desde el IDE).

## Arquitectura (v1 — bien público)

- `PotRoom` — admite entradas (`EnterPot` + `ParticipantType`) hasta llenar el cupo; deniega duplicados (`Can only enter a pot once`) y cupo lleno (`Pot full`); spawnea `Session` con nombre fijo `session` y el mapa de tipos explícito.
- `Session` — ledger de aportes/saldos (`aportadoTotal` / `recibidoTotal`); WARN ante `PlayTurn` incorrecto o duplicado; `PotReturned(turn, amount, contributions)`; al terminar pide saldo a cada jugador, compara con el libro (ERROR + `balanceOk=false` si no cuadra), envía `SessionEnded` y `GameResult`.
- `Participant` — estrategias deterministas (sin `SecureRandom`).
- `Simulacion` — matriz de 66 composiciones vía `AskPattern`, CSV + tabla y conclusiones.

Dependencia de actores: **Apache Pekko 1.1.x** (migración desde Akka por el repositorio autenticado `repo.akka.io`).

## v2 — confianza y verificación

Paquete `dev.freireservices.social_altruism.trust` (Java puro, sin Pekko). Motor determinista con `SplittableRandom`.

**Pregunta:** al pagar a un contratista, ¿qué estrategia conviene según cuántos pícaros hay (`p`) y cuánto tarda en descubrirse un mal trabajo (`d`)?

### Modelo (`TrustConfig`, supuestos — no son datos medidos)

| Parámetro | Default | Rol |
|-----------|---------|-----|
| Rondas `T` | 50 | Horizonte |
| Presupuesto `B` | 1000 | Tope de gasto del inversor |
| HONESTO | entrega `1.3 ×` pagado | Valor recibido |
| PÍCARO | entrega `0.3 ×` pagado | Valor recibido |
| `p` | barrido | Prob. de que un contratista nuevo sea pícaro |
| `d` | barrido | Retraso (rondas) hasta ver la calidad |
| Verificación `c` | 2 | Coste por ronda verificada (`d=0` esa ronda) |
| Cambio `s` | 10 | Coste + una ronda sin trabajo |
| Ruido `ε` | 0.05 | Honesto entrega mal (y se ve mala) con prob. `ε` |

Resultado del inversor = valor entregado − pagado − costes de verificación − costes de cambio.

### Estrategias

| Estrategia | Comportamiento |
|------------|----------------|
| **SANTO** | Paga 40/ronda; nunca cambia |
| **JUSTICIERO** | Paga 40; al **ver** una mala, cambia |
| **GRADUAL** | Empieza en 5; cada buena vista duplica (tope 40); mala → cambia y vuelve a 5 |
| **VERIFICADOR** | Como GRADUAL + verifica siempre |
| **VERIFICADOR_ESCALONADO** | Verifica solo hasta 5 buenas vistas; luego retraso normal |

### Barrido (`TrustSweep`)

`p ∈ [0, 0.80]` paso 0.05; `d ∈ [0, 10]`; 5 estrategias; 500 semillas/celda → `results/trust_grid.csv` y `results/trust_grid.json`.

### Ganadoras en puntos de referencia (medias sobre 500 semillas)

| Escenario | `p` | `d` | Interpretación | Ganadora |
|-----------|----:|----:|----------------|----------|
| Alta confianza | 0.05 | 1 | Pocos pícaros, feedback rápido | **empate** (GRADUAL mean≈231.1 ≈ JUSTICIERO≈228.8; gap &lt; 1 %) |
| Sin instituciones | 0.40 | 6 | Muchos pícaros, feedback lento | **VERIFICADOR_ESCALONADO** (mean≈191.3; GRADUAL≈160.5; VERIFICADOR≈136.5) |

**Lectura:** gradual gana en la mayor parte del mapa; verificar al principio (VERIFICADOR_ESCALONADO) compensa cuando el retraso es grande. Las observaciones llevan `contractorId` para no reaccionar a entregas tardías del contratista anterior tras un cambio.

## Red y fofoca

Extensión del paquete `dev.freireservices.social_altruism.trust` que estudia la **emergencia de confianza y reputación en redes de mundo pequeño** (Watts–Strogatz) comparando una **sociedad de alta confianza** (baja explotación o cumplimiento institucional) frente a un **entorno sin instituciones formales**, donde la disciplina emerge únicamente de experiencia directa, firmeza individual y propagación descentralizada entre vecinos.

### Componentes del modelo

- **Red de mundo pequeño (`Red`)**: grafo no dirigido Watts–Strogatz reproducible (`Red.generar(n, k, p, seed)`) con asignación determinista de comunidades y marcado de nodos puente (`esPuente` si y solo si el nodo enlaza al menos 2 comunidades distintas).
- **Reputación como CRDT G-Counter (`Cuentas`, `TablaReputacion`)**: cada agente mantiene `observado -> (observador -> Cuentas(buenas, malas, ultimaRonda))`. Los contadores son estrictamente monótonos (nunca se decrementan) y la fusión punto a punto toma `Math.max` en los tres campos (conmutativa, asociativa e idempotente). Cada agente solo escribe su propia entrada como observador; el chisme entrante nunca sobrescribe los registros propios.
- **Confianza con decaimiento solo en lectura (`Confianza`)**: el estado CRDT replicado nunca muta al consultar confianza. El decaimiento exponencial \(w = e^{-\lambda (t - t_{\text{últ}})}\) y la distorsión opcional de lectura (`etaLectura`) se aplican únicamente al leer, combinando la media posterior Beta directa con reportes indirectos ponderados por la confianza directa en cada informante (o `pesoDesconocido` cuando no existe historial directo con el informante, sin recursión).
- **Anti-entropía y ruido (`MotorRedConfianza`, `AgenteRedActor`, `RedConfianzaActorRunner`)**: en cada ronda cada agente ejecuta interacciones pareadas de confianza (reutilizando los multiplicadores económicos base de v2), los agentes `TANTEADOR` realizan tanteo activo hacia vecinos con firmeza estimada inferior a `theta`, los agentes `FOFOQUEIRO` emiten a lo sumo una difamación firmada en su propia entrada hacia un vecino activo, y luego cada agente realiza intercambio *push-pull* con `f` vecinos elegidos con semilla (`f = 0` equivale al grupo de control con experiencia directa exclusivamente). Todo fragmento transmitido es una copia fiel de lo que posee el emisor (sujeto únicamente a omisión de reportes con probabilidad `etaOmision`); nadie reescribe jamás entradas ajenas. La distorsión en lectura (`etaLectura`) perturba únicamente la agregación indirecta con factores multiplicativos independientes para buenas y malas, de forma determinista y sin estado. Disponible tanto en motor síncrono determinista para barridos masivos como sobre actores **Apache Pekko Typed** con equivalencia verificada por semilla.
- **Tipos de agente y firmeza operacionalizada (`ParticipantType`)**: se extiende el enum existente con:
  - `TANTEADOR`: pone a prueba activamente a desconocidos y vecinos percibidos como blandos (`firmezaEstimada < theta`), priorizando vecinos sin historial de tanteo; actualiza `firmezaEstimada` según la fracción de defecciones pasadas que recibieron represalia.
  - `FOFOQUEIRO`: difama bajo su propia firma (registra a lo sumo una mala por ronda en su propia entrada sobre un vecino activo sin que medie interacción); la entrada es estructuralmente legítima y monótona y se propaga por el chisme normal sin casos especiales, quedando mitigada cuando los receptores limitan el peso de informantes desconocidos (`pesoDesconocido`).
  - `PUENTE`: nodo con aristas inter-comunidad que prioriza el intercambio de reputación entre comunidades distintas.
  - **Firmeza** \(\in [0, 1]\): probabilidad de que, tras sufrir una defección, el agente (a) rechace cooperar con ese socio durante `R` rondas (asumiendo el coste de oportunidad del excedente cooperativo) y (b) registre y propague la mala experiencia; con probabilidad \(1 - \text{firmeza}\) cede sin represalia ni registro público.

### Inspiración conceptual

Las mecánicas de difusión periódica de tablas de reputación se inspiran conceptualmente en **Apache Gossip** (Apache License 2.0) — específicamente las ideas de rondas periódicas de anti-entropía *push-pull*, acumulación de evidencia/fallos y fusión libre de conflictos — reinterpretadas de forma independiente para el modelo de reputación, sin copiar ni enlazar código externo.

### Experimento `RecienLlegado` y barrido

Un agente nuevo entra en la ronda `t0` sin historial y con firmeza fija; se registran por ronda `explotado_ronda`, `veces_explotado_acum`, `propuestas_tanteo_recibidas`, `rechazos_propios`, `confianza_media_recibida`, `payoff_acumulado`, `ronda_cese_explotacion` (primera ronda a partir de `t0` tras la cual transcurren `W` rondas consecutivas sin explotación) y `ronda_cese_tanteo` (primera ronda a partir de `t0` tras la cual transcurren `W` rondas consecutivas sin propuestas de tanteo).

```bash
# Muestra rápida (n=100, 200 rondas, 5 semillas) → results/trust_<timestamp>.csv + .json
mvn -q exec:java \
  -Dexec.mainClass=dev.freireservices.social_altruism.trust.ExperimentoRecienLlegado \
  -Dexec.args="--sample --n=100 --rondas=200 --seeds=5"

# Barrido cartesiano completo por defecto (f × eta_omision × eta_lectura × firmeza × %tanteador × %fofoqueiro × alpha × peso_desconocido, 30 semillas/celda)
mvn -q exec:java \
  -Dexec.mainClass=dev.freireservices.social_altruism.trust.ExperimentoRecienLlegado
```

Los archivos generados `results/trust_<timestamp>.csv` y `results/trust_<timestamp>.json` están ignorados en `.gitignore`.

