# Contributing

Bug reports, translations and pull requests are welcome.

## Building

JDK 21 is required. `./gradlew build` compiles the mod and runs the tests of the dispatcher core, the jar appears in
`build/libs`.

The build takes Create: Loconautics from its GitHub releases. Its version is set in `gradle.properties`.

## Layout

| Path | What is there |
|---|---|
| `src/main/java/kreiat/dispatch/core` | The dispatcher core: track network, shared journal, planning, forecast. Plain Java, knows nothing about Minecraft |
| `src/main/java/com/roma/kreiatdispatch` | The mod: reads the tracks, carries out the decisions of the core, blocks and items |
| `.../kreiatdispatch/client` | Menus, renderers, Ponder scenes |
| `.../kreiatdispatch/mixin` | Mixins the mod cannot work without |
| `.../kreiatdispatch/mixin/optional` | Mixins that may fail without breaking the mod, most of them for other mods |
| `src/test/java/kreiat/dispatch/core` | Simulated railways for the core |

`Loco.java` moves Loconautics trains. If Loconautics changes, start there and in the mixins.

## Tests

```
./gradlew coreTest                       every test on a few networks
./gradlew coreTest -Ptests="7 2 200"     random networks: first seed, how many, trips on each
```

The names of the tests and of their stations are in Ukrainian.

## Style

- One statement per line, lines up to 120 characters, 4 spaces.
- Comments only where the code cannot speak for itself, mostly about the behaviour of other mods.
- A change in the core needs a test. A change in the traffic rules has to pass random networks too.
- New texts go to `en_us.json` and `ru_ru.json`.

## License of contributions

By sending a pull request you agree that your code is published under the MIT license of this project.
