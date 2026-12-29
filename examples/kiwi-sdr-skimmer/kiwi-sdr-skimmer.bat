@echo off
rem Starts kiwi-sdr-skimmer.jar with vector instructions, which make the decoder faster.
set "jar=%~dp0kiwi-sdr-skimmer.jar"
if not exist "%jar%" set "jar=%~dp0build\libs\kiwi-sdr-skimmer.jar"
java --add-modules jdk.incubator.vector -jar "%jar%" %*
