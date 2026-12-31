# MiniPcbEditor

**English** | [Italiano](README.it.md)

Draw small printed circuit boards and make them on a GRBL 1.1 CNC milling machine, from drawing to toolpaths, in one desktop program. Version 0.4 beta.

![Editor with a sample board](docs/images/editor.png)

## Download

**You do not need to compile anything, and you do not need Java.** On Windows (x64):

1. Open the [Releases](https://github.com/maxLicch/MiniPcbEditor/releases) page and download `MiniPcbEditor-0.4-beta-windows-x64.zip`.
2. Extract the **whole folder**: the program uses the DLLs and the `lib` folder next to it.
3. Run `MiniPcbEditor.exe`.

The executable is for Windows only and is not digitally signed, so Windows may show a warning the first time.
On Linux and macOS, [build the JAR](#build-from-source).

## ⚠️ Safety

This is beta software and it moves a real machine. Use it at your own risk.

- **Never leave the machine unattended**: a person must watch every job from start to finish.
- The Stop, Pause and RESET buttons of the program **do not replace the physical emergency stop**. Keep it within reach.
- **Zero Z again after every tool change**: with a wrong zero, the "safe" height can be inside the material.
- Check the preview first and try the job with `SIMULATOR` or above the material.
- Wear eye protection, keep hands, hair and clothing away from the spindle, and extract the dust: FR4 dust contains glass fibre.
- Tested mainly with a milling cutter. It is not meant for laser machines.
- Use the network connection only on a trusted local network: traffic is not encrypted.
- An AI assistant can move the machine only if you turn that option on in the CNC panel. Stay at the machine while it is on.

## Features

- **Drawing**: round and rectangular pads, tracks, holes, texts and board area, with grid, snap and distance measurement.
- **Mirror and negative** of the drawing.
- **Export**: Gerber, drill, outline and SVG.
- **CNC**: engraving, drilling and cutting toolpaths with preview, jog, work zero and G-code export. Details in [CNC.md](CNC.md) (Italian).
- **AI control through MCP**: an assistant such as Claude Code can read and edit the drawing. Details in [MCP.md](MCP.md) (Italian).
- **Languages**: English, Italian and Spanish, from the **Language** menu.

![CNC panel with the toolpath preview](docs/images/cnc-panel.png)

## Getting started

1. Pick a tool from the toolbar (pad, track, hole, PCB area, text) and draw. Sizes are in millimetres.
2. With **Select**, click an object and edit its values in the Properties panel.
3. Save the project and export the files from the **File** menu.
4. To mill the board, open the **CNC panel**. Choose `SIMULATOR` to try everything without a machine.

The CNC connects with a USB cable, or over the network through [CNCBridge](https://github.com/maxLicch/CNCBridge), the companion program that runs on the computer next to the machine.

## Technology

| | |
|---|---|
| Language | Java 21 |
| User interface | Swing with [FlatLaf](https://www.formdev.com/flatlaf/) |
| Serial port | [jSerialComm](https://fazecast.github.io/jSerialComm/) |
| Machine protocol | GRBL 1.1 |
| AI integration | built-in MCP server (HTTP, local computer only), no extra libraries |
| Build | Maven |
| Windows executable | GraalVM Native Image |

## Build from source

You need Java 21 and Maven.

```bash
mvn package
java -jar target/MiniPcbEditor.jar
```

In IntelliJ IDEA, open the folder and run `it.maxdev.pcbminieditor.MiniPcbEditor`.

On Linux, your user needs access to the serial port: `sudo usermod -aG dialout $USER`, then log in again.

**Windows executable**: with GraalVM 21 and Visual Studio 2022 (Desktop development with C++), run `crea-exe.cmd`. The program opens and closes by itself twice: do not touch it. The result is `target/MiniPcbEditor-windows.zip`.

## License

Copyright 2027 Massimiliano Licchiello. Apache License 2.0: see [LICENSE](LICENSE) and [NOTICE](NOTICE).
