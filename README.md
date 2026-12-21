# Lineworks

**Overhead power networks for Minecraft 1.21.1** · NeoForge 21.1.268 · Kotlin for Forge 5.7.0 · Java 21

Lineworks connects machines that produce and consume Forge Energy (FE). You choose the transmission voltage, route wires between supports, split the load across feeders, and decide which breaker should trip when a workshop starts too many motors at once.

**How much power reaches the factory?** On a 100-block route with 52,000 FE/t available, a direct HV line delivers about **37,559 FE/t**. Stepping up to EHV and back delivers **50,765 FE/t**, including both transformer losses. The same generator can run another 13,206 FE/t of machinery just by changing the route.

[First circuit](#build-your-first-circuit) · [Grid design](#design-a-grid) · [Simulation](#how-the-simulation-works) · [Benchmarks](#solver-benchmarks) · [Build](#build-and-run)

## Build your first circuit

1. Place an LV terminal on the energy face of an FE generator and another on an FE consumer, at most 32 blocks apart. An alternator and an electric motor make a good first test.
2. Use a wrench to point the generator's amber arrow **toward the wire** and the consumer's blue arrow **into the machine**.
3. Right-click each terminal with a filled copper spool. Start the generator.
4. Sneak and right-click a terminal with an empty hand. Hover over the wire to inspect circuit efficiency. Choose **Track** to keep a graph on the client after closing the panel.

For a second motor, put a breaker before a junction box and a disconnect on each outgoing branch. Keep the combined running current below 5 A or give each motor a separate feed. Start both motors together, then stagger their starts. Watch the current on the shared inlet as the motors refill their energy buffers.

## Design a grid

With a fixed FE/t cable limit, you can size a route by comparing its capacity with peak demand. Lineworks also accounts for **where the current flows**. A shared section carries the combined load, parallel paths split current according to resistance, and a long detour can change which breaker trips first.

```mermaid
flowchart TD
    G["Generator · FE output"] --> A["Step up · HV to EHV"]
    A -->|"Long EHV span"| B["Step down · EHV to HV"]
    B --> C["HV distribution bus"]
    C --> D["Substation A · input buffer"]
    C --> E["Substation B · input buffer"]
    D --> F["MV feeder A"]
    E --> H["MV feeder B"]
    F --> I["Breaker · press"]
    F --> J["Breaker · mill"]
    I --> K["Press motor"]
    J --> L["Mill motor"]
    H --> M["Second workshop"]
```

Open the mill breaker and the press still has a path to the bus. The substation supplies short bursts from storage. Its upstream order changes when the new demand persists or the buffer leaves its operating range. A sustained shortage at the generator can still affect both workshops.

### Choosing a wire

| Tier | Voltage | Rated current | Nominal FE/t | Max span | Loss per 100 blocks at rated current |
| --- | ---: | ---: | ---: | ---: | ---: |
| LV · Copper | 128 V | 5 A | 512 | 32 | 20% |
| MV · Insulated | 512 V | 10 A | 4,096 | 64 | 24% |
| HV · Transmission | 2,048 V | 40 A | 65,536 | 128 | 35% |
| EHV · Extra-high voltage | 8,192 V | 80 A | 524,288 | 256 | 4% |

A **span** connects two neighboring supports. A route can contain many spans. Current ratings describe continuous operation. Wires can carry an overload while they heat up, giving protection time to act.

Compare wires at **equal power**. The last column uses a different load in each row. At the default settings, 1 FE/t corresponds to 1.25 W. The simulation uses nominal voltage to convert power to current, then calculates the voltage drop and resistive loss.

```text
current (A)       = power (W) / nominal voltage (V)
voltage drop (V)  = current × resistance
heat loss (W)     = current² × resistance
```

Two identical parallel paths each carry half the current. Each loses a quarter of the original power, so their combined loss is half. Any shared wire before the split still carries the full current.

Transformers cost 1% per conversion by default. On the same 100-block route, **2,000 FE/t** is low enough that direct HV wins. At **52,000 FE/t**, the EHV route wins comfortably. The [line tests](src/test/kotlin/dev/lineworks/power/physics/LongLineCheck.kt) cover both cases.

## How the simulation works

The server keeps **connectivity**, **electrical calculations**, and **energy transfer** separate. A running machine can receive FE every tick even when the circuit needs no new electrical solution.

```mermaid
flowchart TD
    A["Server tick"] --> B{"Topology changed?"}
    B -->|Yes| C["Rebuild affected components"]
    B -->|No| D["Read supply, demand and buffer limits"]
    C --> D
    D --> E{"Unchanged sleeping circuit?"}
    E -->|Yes| F["Skip dispatch"]
    E -->|No| G{"Matching voltage and current vector?"}
    G -->|Yes| H["Reuse electrical solution"]
    G -->|No| I["Solve branches, loops and meshes"]
    H --> J["Apply FE transfers and losses"]
    I -->|Solved| J
    I -->|Budget exhausted| K["Defer work"]
```

### Where the server saves work

- **Local rebuilds.** [GridPlan](src/main/kotlin/dev/lineworks/power/network/GridPlan.kt) tracks connected components by voltage. Closing a switch can merge components. Opening one can split its old component. Unrelated circuits keep their plans. A single huge connected grid can still be expensive to rebuild.
- **Substation boundaries.** The two sides exchange energy through a buffer and have separate circuit graphs. [StationControl](src/main/kotlin/dev/lineworks/power/machine/StationControl.kt) averages demand over 20 ticks and normally waits for three consecutive windows before changing the order. It estimates wire losses from allocated and received FE, so a generator shortage alone does not inflate the estimate.
- **Different algorithms for different shapes.** [Circuit](src/main/kotlin/dev/lineworks/power/physics/Circuit.kt) handles tree branches and simple loops directly. Only complex biconnected sections need the [iterative mesh solver](src/main/kotlin/dev/lineworks/power/physics/MeshSolver.kt), which uses Jacobi-preconditioned conjugate gradients and traverses edges without building a dense matrix.
- **Reuse across ticks.** Matching voltage and demand arrays reuse the previous solution. Small circuits with up to 64 vertices and no iterative mesh also keep three snapshots for recurring patterns. Comparing arrays still costs time as the circuit grows.
- **Bounded scheduling.** A shared [solver budget](src/main/kotlin/dev/lineworks/power/physics/SolverBudget.kt) defaults to 2 ms per server tick across dimensions. The first ready circuit gets a turn even after a costly rebuild. Pending mesh work can resume if its inputs stay the same. Total tick time can exceed this scheduling target.

## Solver benchmarks

One local run on an Intel Core i5-12400F with JDK 21, using 1,000 timed calls per case after warm-up. Each circuit is a straight chain at 128 V. The changing case alternates between 10 A and 11 A at the far end. The steady case repeats 10 A.

| Wire spans | Changing load p50 | Changing load p95 | Steady load p50 | Steady load p95 |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 10.69 µs | 15.77 µs | 0.19 µs | 0.19 µs |
| 10,000 | 110.10 µs | 132.38 µs | 2.22 µs | 2.25 µs |
| 100,000 | 1,295.23 µs | 1,757.66 µs | 28.74 µs | 38.74 µs |

The [benchmark](src/test/kotlin/dev/lineworks/power/physics/CircuitCheck.kt) times **Circuit.solve** only. It excludes graph construction, machine I/O, dispatch, thermal updates, chunk loading, networking and rendering. Mesh-heavy builds have a different cost profile. These results cannot predict server TPS or rank other mods.

### Inspect a running world

Operators with permission level 2 can use the following commands.

| Command | What to look for |
| --- | --- |
| `/lineworks debug visualize` | Toggle circuit activity highlights, then flip a switch. |
| `/lineworks node <x> <y> <z>` | Inspect an individual node and its connections. |
| `/lineworks debug performance` | Check server-side grid timing. |
| `/lineworks debug dump` | Export a snapshot for comparing networks, buffers and loads. |

The [server configuration](docs/lineworks-server.toml) includes voltage, current ratings, resistance tuning, thermal behavior, protection, substation response and monitoring intervals. Change one parameter at a time and compare the same load before and after a server restart.

## Build and run

Use JDK 21 and the checked-in Gradle wrapper. The build reads two local API dependencies from these exact paths and extracts Ponder from the Create JAR.

```text
run/mods/create-1.21.1-6.0.10.jar
run/mods/Jade-1.21.1-NeoForge-15.11.0.jar
```

```sh
./gradlew build
./gradlew checkCircuit -PbenchmarkCircuit -PreportLines
```

The first command runs the circuit checks and produces `build/libs/lineworks-0.1.0.jar`. The second prints solver timings and line measurements. The EHV measurements cover the wire itself. The comparison test also applies the two transformer efficiencies.

Install the mod and Kotlin for Forge on both client and server. Jade adds tooltips and Ponder provides interactive lessons. Some [crafting recipes](src/main/resources/data/lineworks/recipe/power) require Create, Create Crafts & Additions, Create: New Age or Create: Nuclear.

> **World compatibility** — Lineworks uses its own registry namespace. Back up worlds from the original Skyblock prototype and migrate block and item IDs before opening them with this standalone build.
