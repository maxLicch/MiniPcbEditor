@echo off
rem ============================================================
rem  Crea MiniPcbEditor.exe con GraalVM Native Image (Windows x64).
rem  Risultato: target\windows\MiniPcbEditor\  e  target\MiniPcbEditor-windows.zip
rem  Servono: GraalVM 21 e Visual Studio 2022 con "Sviluppo di applicazioni desktop con C++".
rem  GraalVM viene cercato in GRAALVM_HOME, poi in C:\Program Files\Java\graalvm*, poi in JAVA_HOME.
rem ============================================================
setlocal EnableExtensions DisableDelayedExpansion
