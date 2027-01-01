<div align="center">

<img src="docs/images/icon.png" width="160" alt="">

<img src="docs/images/logo.png" width="560" alt="Create: Physics Train Logistics">

**Automatic railway logistics for [Create: Loconautics](https://github.com/Creators-of-Locomotion/Create-Loconautics) trains**

Minecraft 1.21.1 | NeoForge | [Download](https://github.com/romanuk2003m5s-glitch/create-physics-train-logistics/releases) | [Guide](docs/guide.md) | [Українською](README.uk.md)

</div>

Create: Loconautics turns Create trains into real physical vehicles. This addon gives them someone to run the
railway: you show where cargo is loaded and where it is needed, and a dispatcher does the rest. Trains pass each
other on a single track, fetch and leave wagons, refuel, get help on a heavy climb and go back to the depot.
No signals and no written schedules are required.

![Map of the railway](docs/images/map.png)

## What it does

**Dispatcher**
- Keeps an eye on the stocks and sends a train before something runs out.
- Plans the way for every train, so that they meet at passing loops and never block each other.
- Takes one-time orders, repeating trips, queues of tasks and routes with several stops.
- Shows what is wrong and how to fix it, and suggests where an extra track would help.

**Trains and wagons**
- A villager or an animal with a driver's hat drives the locomotive: starts and stops the engine, turns on the
  lights at night, in the rain and in tunnels, honks at whoever stands on the rails.
- Locomotives prefer to run nose first: they use turning loops or go around their own wagons.
- Wagons are left, picked up, sorted and pushed out of the way, like on a real railway.
- A shunter is assigned to a station, sorts wagons there and builds trains in advance.
- If a train is too heavy, a helper engine is brought and coupled behind the locomotive.
- Low on fuel? The train goes to refuel first and continues its trip afterwards.

**Blocks and items**
- Railway Ticker and Dispatcher Desk: the dispatcher's workplace with the map, timetable and orders.
- Railway Pointer: shows where trains load, unload and refuel. It is a wrench too.
- Track Cleaner: a blade with a drill that clears blocks off the track.
- Mechanical Board: a split-flap screen with departures, stocks, the map or the timetable.
- Main, junction, shunting and obstacle signals, station signs and station clocks. They only inform, trains run
  without them.

Every item has Ponder scenes: hover over it and hold `W`.

## Screenshots

| | |
|---|---|
| ![Trains](docs/images/trains.png) What every train is doing | ![Timetable](docs/images/timetable.png) Timetable with a forecast |
| ![New task](docs/images/new-task.png) Ordering a trip | ![Wagons](docs/images/wagons.png) Locomotives and wagons |
| ![Stations](docs/images/stations.png) Stations and stocks | ![Problems](docs/images/problems.png) Problems and suggestions |
| ![Loading](docs/images/ponder-loading.png) Ponder: pointing out a loading place | ![Clearing the track](docs/images/ponder-clearing-track.png) Ponder: clearing the track |

## Requirements

| Mod | Version |
|---|---|
| Minecraft | 1.21.1 |
| NeoForge | 21.1.228 or newer |
| Create | 6.0.10 |
| Sable | 2.0.5 or newer, 2.x |
| Create: Aeronautics | the version your Loconautics build asks for |
| Create: Loconautics | 0.1.5 BETA or newer 0.1.x, tested with 0.1.5 BETA and [0.1.6-indev.561](https://github.com/Creators-of-Locomotion/Create-Loconautics/releases/tag/0.1.6-indev.561) |

Works together with, but does not need: JEI, Create Simurail, Create: Steam 'n' Rails, Create: Electro Energetics.

## Installation

1. Install NeoForge for Minecraft 1.21.1 and the mods from the table above.
2. Download `kreiat-dispatch-<version>.jar` from [Releases](https://github.com/romanuk2003m5s-glitch/create-physics-train-logistics/releases).
3. Put it into the `mods` folder. For multiplayer it is needed both on the server and on every client.
4. Back up your world before the first start. Loconautics itself is still in development.

## Quick start

1. Build a railway with Create stations and a Loconautics locomotive with at least one wagon.
2. Place a **Dispatcher Desk** (works by itself) or a **Railway Ticker** with a seat next to it. For the ticker, sit a
   villager or an animal on the seat and click it with an empty hand.
3. Sit another villager or animal in the locomotive and click it with a **Driver's Hat**.
4. Take the **Railway Pointer**, hold `Alt` and choose *Loading*. Click the loader by the tracks, then the storage
   the goods come from.
5. Choose *Unloading* and do the same at the other station. Click the finished point to set what is needed there
   and how much to keep.
6. Open the desk. The dispatcher sends a train as soon as something is missing, or press **New task** and order a
   trip yourself.

The full [guide](docs/guide.md) covers depots, shunters, helper engines, liquids, refuelling, boards and signals.

## Known limits

- Only Create: Loconautics trains are dispatched. Ordinary Create trains are not supported yet.
- Loconautics changes quickly. A build other than the tested one may need an update of this addon.
- Long trains are heavy for the physics engine, with or without this addon.
- A wagon left on the main line by hand is not moved without permission, so a locomotive may have to wait for it.

## Building

You need JDK 21 and internet access for the dependencies.

```
./gradlew build
```

The jar appears in `build/libs`. The dispatcher core does not depend on Minecraft, and its tests run on simulated
railways:

```
./gradlew coreTest
```

See [CONTRIBUTING.md](CONTRIBUTING.md) for the layout of the code.

## Reporting problems

Open an [issue](https://github.com/romanuk2003m5s-glitch/create-physics-train-logistics/issues) and attach `latest.log`, the versions of Create, Sable and
Loconautics, and a screenshot of the *Problems* tab if the trains are stuck.

## License

The code, data and translations are under the MIT license, the art is all rights reserved. Modpacks are welcome. See
[LICENSE](LICENSE).

## Credits

- [Create](https://github.com/Creators-of-Create/Create) by simibubi and the Create team
- [Create: Loconautics](https://github.com/Creators-of-Locomotion/Create-Loconautics) by Lycoris, MDLOP, Basilforrealss, TugKanTheMan and Hatchet
- Sable and Create: Aeronautics by their authors

This is an unofficial addon. It is not affiliated with or endorsed by the authors of these mods, Mojang or Microsoft.
