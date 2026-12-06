# MkExp

> **Vibe warning:** This plugin was vibe-coded. I have not reviewed the code and take no responsibility for any bugs, data loss, or issues caused by running it. Use at your own risk.

PaperMC 26.3 plugin for converting player XP into Bottles o' Enchanting.

## Commands

| Command | Description | Permission | Default |
| --- | --- | --- | --- |
| `/getxp help` (`/mkexp`, `/getxphelp`) | Show interactive plugin help | `mkexp.help` | `true` |
| `/getxp <bottles>` | Convert XP into `<bottles>` experience bottles | `mkexp.getxp` | `true` |
| `/getxp max` (`/getxpmax`) | Convert as much XP as fits in inventory | `mkexp.getxpmax` | `true` |
| `/getxp info` (`/getxpinfo`) | Show current XP and possible bottle count | `mkexp.getxpinfo` | `true` |
| `/getxpextractor [player] [amount]` | Give an XP Extractor block | `mkexp.admin` | `op` |

## XP Extractor

Crafted in a Crafting Table from 4× Stone, 4× Bottle o' Enchanting, and 1× Slimeball (or Slime Block) in the center (either alternating pattern):

```text
S E S      E S E
E L E  or  S L S
S E S      E S E
```

Stand and crouch on the placed block to extract XP — speed ramps up non-linearly over time. Place a Hopper below pointing into a Chest (or other storage container) to route bottles there instead of your inventory.

## Configuration

- `plugins/MkExp/config.yml` — per-bottle XP cost range (`xp-per-bottle.min` / `max`, default `11`) and extractor speed ramp (`extractor.start-bottles-per-second`, `acceleration`, `exponent`).
- `plugins/MkExp/messages.yml` — MiniMessage translations (Polish by default).

## Build & Dev Server

Requires Java 25.

```bash
make build   # builds build/libs/MkExp-1.1.0.jar
make server  # sets up and starts a local Paper 26.3 dev server
```

## License

[Apache 2.0](LICENSE)
