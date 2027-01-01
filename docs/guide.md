# Guide

[Українською](guide.uk.md) | [Back to the main page](../README.md)

Everything below is also shown in the game: hover over an item of the mod and hold `W` to open its Ponder scenes.

## Contents

1. [Dispatcher](#1-dispatcher)
2. [Drivers](#2-drivers)
3. [Loading, unloading and refuelling points](#3-loading-unloading-and-refuelling-points)
4. [Orders](#4-orders)
5. [Depot, shunter and helper engine](#5-depot-shunter-and-helper-engine)
6. [Locomotives and wagons](#6-locomotives-and-wagons)
7. [Tracks](#7-tracks)
8. [Track cleaner](#8-track-cleaner)
9. [Board, signals, signs and clocks](#9-board-signals-signs-and-clocks)
10. [Multiplayer](#10-multiplayer)
11. [If a train does not move](#11-if-a-train-does-not-move)
12. [Settings](#12-settings)
13. [Recipes](#13-recipes)

## 1. Dispatcher

The dispatcher works at one of two blocks:

- **Railway Ticker.** Place a seat next to it, sit a villager or an animal down and click it with an empty hand.
  Sneak and click to dismiss it.
- **Dispatcher Desk.** Works without anybody. Desks placed side by side merge into one.

Click the ticker, the desk or the dispatcher to open the menu:

| Tab | What is there |
|---|---|
| Map | All tracks, stations, trains and parked wagons. Point at a train to see where it goes |
| Trains | What every train is doing now, and the timetable by train and by station for the next minutes |
| Wagons | Every locomotive and wagon, its name, type, owner and permissions |
| Stations | What each station gives and receives, how much is there and how much to keep |
| Problems | What is in the way now and what could be better |

## 2. Drivers

![Hiring a driver](images/ponder-driver.png)

1. Sit a villager or an animal down on any seat of the locomotive. For now it is just a passenger.
2. Click it with a **Driver's Hat**. It becomes the driver, and the locomotive gets the tick *Run by the dispatcher*.
3. Sneak and click the driver with an empty hand to take the hat back.

The mod never puts anyone into a cab by itself. A ticked train without a driver stays where it is, and the Problems tab
says so.

The driver can use the Loconautics buttons, switches and levers in the cab. Just label them:

| Button | Examples of labels |
|---|---|
| Start the engine | `engine`, `motor`, `diesel`, `starter`, `ignition`, `start` |
| Stop the engine | `stop engine`, `engine off`, `kill engine` |
| Engine of a booster car | `booster engine`, `wagon engine` |
| Front light | `light`, `headlights`, `front light`, `high beam` |
| Rear light | `rear light`, `taillights`, `reverse light` |
| Horn | `horn`, `whistle`, `honk` |
| Track cleaner | `cleaner`, `plough`, `snowplow`, `sweeper` |

Small typos are fine, labels in Russian and Ukrainian work too. Brakes, throttle and couplers are left alone. You can add
your own names in the [settings](#12-settings).

## 3. Loading, unloading and refuelling points

Points are made with the **Railway Pointer**. Hold `Alt` to choose the mode: loading, unloading, refuelling or a plain
wrench.

**Loading.** Click the loader by the tracks, then the storage the goods come from. If the storage is far away and the
goods travel by belt, click the funnel that lets them out as well: it opens only while a train is loading. Several
storages can be added, and a Create stock ticker adds its whole network.

**Unloading.** Click the unloader, then the storage the goods should end up in.

**Refuelling.** Click the hose or the fluid interface by the tracks, then the tank of fuel.

**Liquids** work the same way: click the hose or the fluid interface, then the tank. If the tank is still empty, hold
a bucket of the liquid in the other hand.

The point belongs to the nearest station by itself. Click a finished point to open its settings:

- *Loading*: put items or Create filters into the slots, and only these will be taken. Empty slots mean everything.
- *Unloading*: put in what is needed here and scroll to set how much to keep. Once there is less, a train is on its way.

Sneak and click with the pointer to remove a point.

The train stops so that the hatch of the wagon meets the loader. Hatches are found by themselves. To use a certain
spot, click it on the wagon with the pointer: this is the *contact point*. A loader from another mod has to be clicked
once, after that the dispatcher knows this block.

![Refuelling](images/ponder-refuelling.png)

## 4. Orders

![New task](images/new-task.png)

The dispatcher sends trains by itself when goods run short. To order a trip yourself, press **New task**:

- **Carry cargo.** Choose what to carry. Where from and where to is filled in at once, but can be changed.
- **Move wagons.** Tick the wagons and choose the station where they should stand.
- **Own route.** Any number of stops: load, unload, leave wagons or just stop.

A trip can be run once or repeated every few minutes. The dispatcher picks the nearest free locomotive and suitable
wagons. Press **Change** to pick them yourself. If nobody is free, the order waits in the queue.

## 5. Depot, shunter and helper engine

![Shunter](images/ponder-shunter.png)

- **Depot.** Open the Stations tab, choose a station and press *Make a depot*. Trains and wagons without work wait there.
- **Shunter.** In the Wagons tab set the locomotive's subtype to *shunter* and choose its station in *Based at*. It
  sorts wagons, puts them under the loader and builds trains in advance, only on the tracks of its station. If there
  is no shunter, the train does this work itself.
- **Helper engine.** A wagon with its own engine, called a tractor in the menus. It waits in the depot. When a train is
  too heavy, another locomotive brings the helper, and it is coupled right behind the train's locomotive.

## 6. Locomotives and wagons

![Wagons](images/wagons.png)

Click a locomotive or a wagon in the Wagons tab to change its settings:

- name, type and subtype;
- the cargo a wagon is kept for;
- *May be loaded*: the dispatcher may use the wagon for cargo;
- *May be moved*: the dispatcher may move the wagon if it blocks the track;
- *Shared*: every player may use the wagon.

Whoever built the wagon owns it.

## 7. Tracks

No signals and no extra stations are needed. The dispatcher studies the track by itself and finds passing loops,
turning loops and dead ends.

- **Passing loop.** Needed on a single track with several trains. It has to be longer than the longest train.
- **Turning loop or run-around track** near the last station lets the locomotive lead on the way back.
- Keep stations a few blocks away from switches, and do not build posts and walls close to the track.
- Do not leave wagons on the main line. Use side tracks or the depot.

The Problems tab shows places that are too tight or too short and draws what could be added.

## 8. Track cleaner

![Clearing the track](images/ponder-clearing-track.png)

Place it in front of a locomotive, under the coupler. Several blocks side by side become one blade. Rotation from behind
lowers the blade and spins the drill.

- Wrench on the blade: with or without the drill.
- Wrench on the beam: pistons and the distance between them.
- Any block in hand covers the blade or the stripes, an empty hand takes it back.

Label the lever in the cab `cleaner`, and the driver switches it on before an obstacle. If blocks close the track for
another train, the dispatcher sends a locomotive with a cleaner.

## 9. Board, signals, signs and clocks

- **Mechanical Board.** Click a desk with the board in hand to link it, then place it anywhere. Boards side by side
  become one screen. It needs rotation from any edge. Click the screen with a wrench to choose what it shows: trains,
  departures, stock, map, graph or the next train at this track.
- **Signals** stand beside the track with their lamps towards the train. Green: the way is clear. Yellow: only the
  nearest stretch is free. Red: occupied. They only inform.
- **Junction signal.** The upper lamps are for the straight track, the lower ones for the branch.
- **Obstacle signal** lights up when blocks lie on the track.
- **Station Sign** finds the name of the nearest station by itself. Signs side by side become one.
- **Station Clock** shows the time of the world and fits on a post, a wall or a ceiling.

## 10. Multiplayer

- The mod is needed on the server and on every client.
- Every player has a dispatcher of their own. It uses the trains, wagons and points of this player and the shared
  wagons of others.
- All dispatchers on a server know about each other's trains, so trains of different players pass each other safely on
  the same tracks.
- Only the owner and server operators can change a train, a wagon or a point.

## 11. If a train does not move

Open the Problems tab first. The usual reasons:

| What you see | What to do |
|---|---|
| No driver | Sit someone down in the locomotive and give them a Driver's Hat |
| Not run by the dispatcher | Wagons tab, click the locomotive, tick *Run by the dispatcher* |
| Low fuel | Make a refuelling point, or fill the tank by hand |
| The track is taken | Another train has the right of way, or a wagon is parked there |
| No wagon reaches here | Move the loader closer to the track, or set a contact point on the wagon |
| Nothing loads this cargo | Make a loading point for it at some station |

## 12. Settings

Mods > Create: Physics Train Logistics > Config. On a server only operators can change them.

- **Buttons**: your own names for the buttons in the cab, separated by commas. The driver never touches the buttons
  listed under *Never touch*.
- **Trains**: speed, when to use the lights and the horn, when to switch the engine off, spare fuel, helper engines,
  clearing the tracks, chat messages.

The same settings are in the file `config/kreiat_dispatch-common.toml`.

## 13. Recipes

All recipes are shown in JEI. In short: the ticker is made of a Create station, a gold ingot and glass; the desk of
brass, railway casing, an electron tube and a lever; the hat of red and white wool and a brass nugget; the pointer of
gold, a cogwheel, a redstone torch and a stick.
