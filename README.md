<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/logo-dark.svg">
    <img src="docs/logo.svg" width="460" alt="Lineworks">
  </picture>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Minecraft-1.21.1-559944" alt="Minecraft 1.21.1">
  <img src="https://img.shields.io/badge/NeoForge-21.1.268-e87934" alt="NeoForge 21.1.268">
  <img src="https://img.shields.io/badge/Kotlin-for%20Forge-7F52FF?logo=kotlin&amp;logoColor=white" alt="Kotlin for Forge">
  <a href="#benchmarks"><img src="https://img.shields.io/badge/solver-blazingly%20fast%E2%84%A2-008c88" alt="Solver benchmarks"></a>
  <img src="https://img.shields.io/badge/magic%20smoke-included-cc493a" alt="Magic smoke included">
</p>

<p align="center">
  <b>English</b> · <a href="README.ru.md">Русский</a> · <a href="README.ru-mat.md">Русский-матерный</a>
</p>

<h3 align="center">One reactor. Twelve workshops. Who turned on the mill?</h3>

<p align="center">
  Overhead power lines for Minecraft, written in Kotlin.<br>
  Your machines speak FE. Your wires have opinions about amps.
</p>

<p align="center">
  <a href="#why">Why</a> · <a href="#features">Features</a> ·
  <a href="#start">Quick start</a> · <a href="#wires">Wire guide</a> ·
  <a href="#grid">Grid design</a> · <a href="#engine">Under the hood</a> ·
  <a href="#benchmarks">Benchmarks</a> · <a href="#build">Build</a>
</p>

<a id="why"></a>
## 🤔 Why does this exist?

Because at some point we looked at a perfectly good Minecraft factory and thought, *you know what this needs? A substation.*

Say you've got a generator, a factory 100 blocks away, and 52,000 FE/t to play with. You can afford the fancy yellow wire. Should you bother?

```text
Same generator. Same factory. Same 100 blocks.

HV straight to the factory       37,559 FE/t  ██████████████░░░░░░
EHV with two transformers        50,765 FE/t  ████████████████████
                                 ───────────
Extra power at the other end    +13,206 FE/t
```

Yep. Both transformers already took their cut. Now try the same thing with **2,000 FE/t** and the cheaper route wins. Congratulations, you've just done a cost-benefit analysis in a block game.

<a id="features"></a>
## ✨ Features

### 🧵 The long way around actually costs you

With a fixed-throughput FE cable, the big question is usually whether the cable can handle your machine. In Lineworks, moving the machine to the other side of a mountain changes the answer. Longer wires have more resistance. Parallel paths share current. Run two shiny new lines off one tiny copper lead and, well, we found your bottleneck.

### 🔥 The rating is a warning

A 5 A wire can carry 6 A. How long you get away with it depends on the heat, the load and your breaker settings. A brief motor startup and a sustained overload deserve different responses. You can tune the breakers, give the local one time to trip first, and watch the whole thing unfold on a graph.

### 🏭 One very large generator is a perfectly reasonable life choice

Build a high-voltage backbone, put a substation at each workshop, then split the local feeds. HV and EHV equipment needs actual multiblock hardware. Leave some room in the transformer yard. You'll want more room in the transformer yard.

### 📈 Finally, evidence

Sneak and right-click with an empty hand to open the meter. Hover over a wire for circuit efficiency. Hit **Track**, walk over to the suspect machine and flip its switch. The client keeps the graph. Tracking a block won't keep its chunk loaded.

<a id="start"></a>
## ⚡ Quick start

Grab an FE generator, a motor, two LV terminals, a wrench and a filled copper spool. If you have Ponder, the spool's **Your first motor** scene walks you through it.

1. Place an LV terminal on the energy face of an FE generator and another on an FE consumer, at most 32 blocks apart. An alternator and an electric motor make a good first test.
2. Use a wrench to point the generator's amber arrow **toward the wire** and the consumer's blue arrow **into the machine**.
3. Right-click each terminal with a filled copper spool. Start the generator.
4. Sneak and right-click a terminal with an empty hand. Hover over the wire to inspect circuit efficiency. Choose **Track** to keep a graph on the client after closing the panel.

For a second motor, put a breaker before a junction box and a disconnect on each outgoing branch. Start both motors together, then stagger their starts. Watch the current on the shared inlet as the motors refill their energy buffers.

> **Both motors run fine on their own?** Check the shared wire first. Two motors at 256 RPM can draw nearly 10 A together. Staggering their starts helps with the initial surge. For a sustained 10 A load, give them separate feeds.

<a id="wires"></a>
## 🧶 Which spool do I grab?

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

So why does HV say **35%** while copper says **20%**? Look at the current column. The HV row describes 65,536 FE/t of input. The copper row describes 512. Send the same 512 FE/t through both and HV barely breaks a sweat.

Each voltage conversion costs 1% by default. That's why a pair of transformers can lose to a short piece of wire. The opening example comes from the [line tests](src/test/kotlin/dev/lineworks/power/physics/LongLineCheck.kt), so you can run the numbers yourself.

<a id="grid"></a>
## 🏗️ How to keep the lights on

Here's a factory where the mill can have a very bad afternoon without taking the press down with it.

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

If the mill overloads its branch, a correctly set local breaker can open before the backup feeder does. The press still has a path to the bus. The two workshops also have independent buffers, so a short spike can come out of local storage.

There are limits to this arrangement. If the reactor runs out of fuel, everybody gets a few seconds to reflect on their decisions.

<a id="engine"></a>
## 🔬 What happens when you flip a switch?

Three different jobs tend to get lumped together as “updating the network”.

1. **Rebuild** — figure out what's connected to what.
2. **Solve** — figure out where the current goes and how much voltage drops.
3. **Apply** — actually move FE, account for losses and update the equipment.

A motor can receive power 20 times a second without making the server rediscover the route to the reactor 20 times a second.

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

### ✂️ How local is local?

[GridPlan](src/main/kotlin/dev/lineworks/power/network/GridPlan.kt) tracks connected components separately for each voltage. Close a switch and two components may merge. Open it and one component may split. Only the affected components need new plans.

If you wire the entire city into one enormous circuit, the affected component can be… the entire city. This is where substations earn their floor space.

### 📦 A substation buys power in bulk

The input and output belong to separate circuit graphs. Energy crosses the boundary through a buffer. [StationControl](src/main/kotlin/dev/lineworks/power/machine/StationControl.kt) averages local demand over 20 ticks and normally waits for three consecutive windows before changing the upstream order. If the buffer leaves its operating range, it starts correcting sooner.

Suppose a workshop needs 1,647 FE/t but only 1,461 arrives. If that difference is all wire loss, the next estimate is about 1,857 FE/t. The controller checks how much energy the grid actually allocated first. A generator running out of power shouldn't convince every substation to start ordering twice as much.

### 🕸️ Some of you will build spaghetti

A straight line, a tree and a tangled mesh have very different costs. [Circuit](src/main/kotlin/dev/lineworks/power/physics/Circuit.kt) handles branches and simple loops directly. It splits more complicated graphs into biconnected sections, so one gnarly loop doesn't force an iterative solve across every wire in town.

For the curious, [MeshSolver](src/main/kotlin/dev/lineworks/power/physics/MeshSolver.kt) uses conjugate gradients with a Jacobi preconditioner. It walks the wires to compute matrix-vector products. A dense matrix for 100,000 nodes would make for a very short Minecraft session.

### ♻️ Didn't we just solve this?

Same voltage and current vector? Reuse the last solution. Small circuits with up to 64 vertices and no iterative mesh also keep three snapshots. That's handy when rounding to whole FE makes a machine alternate between two almost identical loads. Comparing those arrays still costs time, as the numbers below show.

The [solver budget](src/main/kotlin/dev/lineworks/power/physics/SolverBudget.kt) defaults to 2 ms per server tick across dimensions. The first ready circuit gets a turn even after an expensive rebuild. Pending mesh work can resume if its inputs stay the same. The budget controls scheduling, so total tick time can still exceed 2 ms.

<a id="benchmarks"></a>
## 🚀 Blazingly fast™ according to the benchmark we wrote

One local run on an Intel Core i5-12400F with JDK 21, using 1,000 timed calls per case after warm-up. Each circuit is a straight chain at 128 V. The changing case alternates between 10 A and 11 A at the far end. The steady case repeats 10 A.

| Wire spans | Changing load p50 | Changing load p95 | Steady load p50 | Steady load p95 |
| ---: | ---: | ---: | ---: | ---: |
| 1,000 | 10.69 µs | 15.77 µs | 0.19 µs | 0.19 µs |
| 10,000 | 110.10 µs | 132.38 µs | 2.22 µs | 2.25 µs |
| 100,000 | 1,295.23 µs | 1,757.66 µs | 28.74 µs | 38.74 µs |

The [benchmark](src/test/kotlin/dev/lineworks/power/physics/CircuitCheck.kt) times **Circuit.solve** only. It excludes graph construction, machine I/O, dispatch, thermal updates, chunk loading, networking and rendering. Mesh-heavy builds have a different cost profile. These results cannot predict server TPS or rank other mods.

In other words, the 100,000-span row tells you how fast the math runs on one very long wire. Please don't quote it to your server admin as a building permit.

## 🩺 Okay, but why is *my* factory slow?

Operators with permission level 2 can use the following commands.

| Command | What to look for |
| --- | --- |
| `/lineworks debug visualize` | Toggle circuit activity highlights, then flip a switch. |
| `/lineworks node <x> <y> <z>` | Inspect an individual node and its connections. |
| `/lineworks debug performance` | Check server-side grid timing. |
| `/lineworks debug dump` | Export a snapshot for comparing networks, buffers and loads. |

The [server configuration](docs/lineworks-server.toml) includes voltage, current ratings, resistance tuning, thermal behavior, protection, substation response and monitoring intervals. Change one parameter at a time and compare the same load before and after a server restart.

<a id="build"></a>
## 🛠️ Build it yourself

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

Install the mod and Kotlin for Forge 5.7.0 on both client and server. Jade adds tooltips and Ponder provides interactive lessons. Some [crafting recipes](src/main/resources/data/lineworks/recipe/power) require Create, Create Crafts & Additions, Create: New Age or Create: Nuclear.

> **World compatibility** — Lineworks uses its own registry namespace. Back up worlds from the original Skyblock prototype and migrate block and item IDs before opening them with this standalone build.
