🌐 \*\*Language:\*\* English | \[Русский](README.ru.md)



\# SitDecor



A lightweight sitting plugin for survival servers.



\## 🎮 Controls

\* \*\*Sit:\*\* Stand still, hold `Shift` + `Ctrl`, then release `Shift` (within 1 second).

\* \*\*Stand up:\*\* Press `Shift`.

\* \*\*Keep your body still:\*\* Hold `Space`.



\## 📥 Installation

1\. Download the latest `.jar` file from \[Releases](../../releases).

2\. Put the `.jar` into the `plugins/` folder and \*\*restart\*\* the server. \*(Do not use `/reload`)\*



\## ⚙️ Configuration (`config.yml`)

\* `any-block`: Sit on any solid block.

\* `categories`: Carpets, slabs, and stairs by group.

\* `exclude`: Blocked materials.

\* `reach-side: 3`, `reach-up: 4`, `reach-down: 2`: Interaction reach limits.



\## 🛠️ Build \& Compatibility

\* \*\*Build:\*\* `mvn package` (Java 21)

\* \*\*Compatibility:\*\* Spigot, Paper, Purpur, Pufferfish `1.21.4–1.21.11` \*(Beta)\*



\## ⚠️ Known Limitations

\* Reach in the game is a sphere while the plugin zone is a box, so near the edges a block may be highlighted, but the action is cancelled.

\* A server plugin cannot restrict the player's camera movement.



\---

\*Power Studio, made with AI assistance.\*

