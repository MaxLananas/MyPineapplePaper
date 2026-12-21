MyPineapplePaper is a fork of [Paper](https://github.com/PaperMC/Paper) and inherits its licensing.

As such, MyPineapplePaper is licensed under the
[GNU General Public License version 3](licenses/GPL.md), which Paper inherits from Spigot,
which in turn inherits it from the original Bukkit and CraftBukkit projects.

The upstream sources are not stored in this repository. They are fetched at build time from the exact
Paper commit in `gradle.properties` (`paperRef`), together with their own notices: `LICENSE.md`,
`paper-api/LICENCE.txt`, `paper-server/LICENCE.txt` and `paper-server/LGPL.txt`.

Paper authors who chose the more permissive [MIT License](licenses/MIT.md) for their own contributions are
listed in [Paper's LICENSE.md](https://github.com/PaperMC/Paper/blob/1f0289c0fb4ee09305f07053638e58b2a015975c/LICENSE.md).
That choice still applies to their code. The build layout (`build.gradle.kts`, `settings.gradle.kts` and the
`build.gradle.kts.patch` files) follows [paperweight-examples](https://github.com/PaperMC/paperweight-examples)
and [Folia](https://github.com/PaperMC/Folia).

Minecraft itself is not included and stays under the [Minecraft EULA](https://www.minecraft.net/eula).
