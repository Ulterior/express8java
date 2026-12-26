# express8java: FT8 decoder and encoder in Java

express8java decodes 15-second FT8 recordings, makes FT8 signals and draws spectrograms, for Java 17 and later.
It is plain Java, with no native libraries, and needs no special start options.

**New in 1.1: [`--extra-deep`](#--extra-deep)** (`extraDeep` in the library) decodes signals that are about 1 dB
weaker, and many more next to strong ones. In the 54 test recordings it finds 458 messages instead of 417.
[Known callsigns](#known-callsigns-apriori) now help with many more signals, too.

### Why strong signals were missed

It was a real bug, and WSJT-X's own code has it too. The search scores each frequency for signals starting near the normal
time, then checks only the best 1,000. The normal band has 1,217. A strong signal starting more than 0.4 s off scores very
badly there, so it could be among the 217 never checked. Since version 1.1.2 all of them are checked:

| Messages in the 54 test recordings | Before | Now |
|---|---|---|
| Depth 1 | 343 | 353 |
| Depth 2 | 403 | 417 |
| Depth 3 | 415 | 429 |
| Depth 2, `--extra-deep` | 444 | 458 |
| Depth 3, `--extra-deep` | 448 | 464 |

Every message found before is still found.
[More about it](https://github.com/Ulterior/express8c/blob/main/OPTIMIZATIONS.md#strong-signals-that-were-missed)

### Example and speed

![Spectrogram of a recording with 23 decoded messages](https://raw.githubusercontent.com/Ulterior/express8java/main/docs/spectrogram.png)

**Decoding speed comparison** on 2 cores of an Intel Xeon server (virtual machine, 8 GB of memory, Linux x64):

| Project | Depth 1 ST | Depth 2 ST | Depth 3 ST | Depth 1 MT4 | Depth 2 MT4 | Depth 3 MT4 |
|---|---|---|---|---|---|---|
| [express8c](https://github.com/Ulterior/express8c) (C) | 15 ms | 36 ms | 87 ms | 9 ms | 22 ms | 52 ms |
| [express8js](https://github.com/Ulterior/express8js) (JavaScript, Node.js 22) | 126 ms | 302 ms | 669 ms | – | – | – |
| [express8net](https://github.com/Ulterior/express8net) (C#, .NET 10) | 45 ms | 96 ms | 202 ms | 25 ms | 54 ms | 114 ms |
| [express8java](https://github.com/Ulterior/express8java) (Java 21) | 71 ms | 132 ms | 221 ms | 38 ms | 74 ms | 123 ms |
| [express8rust](https://github.com/Ulterior/express8rust) (Rust) | 18 ms | 39 ms | 78 ms | 11 ms | 24 ms | 45 ms |

ST is 1 thread and MT4 is 4 threads, which share the 2 cores here. The times are averages per 15-second recording over the
54 test recordings, for the decoding alone, once the program has warmed up. express8js always uses 1 thread.

express8c 1.3, express8js 1.2 and express8net 1.2 find more messages than the others: 430 instead of 417 at depth 2 and 447 instead of 429 at depth 3.

With `--extra-deep`, which finds more messages (in express8java 458 instead of 417 at depth 2, and 464 instead of 429 at depth 3; express8c 1.3, express8js 1.2 and express8net 1.2 find 481 and 494):

| Project | Depth 2 ST | Depth 3 ST | Depth 2 MT4 | Depth 3 MT4 |
|---|---|---|---|---|
| [express8c](https://github.com/Ulterior/express8c) (C) | 94 ms | 146 ms | 57 ms | 85 ms |
| [express8js](https://github.com/Ulterior/express8js) (JavaScript, Node.js 22) | 773 ms | 1251 ms | – | – |
| [express8net](https://github.com/Ulterior/express8net) (C#, .NET 10) | 217 ms | 307 ms | 124 ms | 169 ms |
| [express8java](https://github.com/Ulterior/express8java) (Java 21) | 312 ms | 529 ms | 172 ms | 290 ms |
| [express8rust](https://github.com/Ulterior/express8rust) (Rust) | 91 ms | 176 ms | 53 ms | 99 ms |

It is a translation of [express8c](https://github.com/Ulterior/express8c), the C version. On the 54 test
recordings, both find exactly the same messages at every depth. There are also versions in
[C#](https://github.com/Ulterior/express8net) and [JavaScript](https://github.com/Ulterior/express8js).

**Contents:**
[Quick start](#quick-start) ·
[Library](#library) ·
[Threads](#threads) ·
[Decoder program](#decoder-program) ·
[Spectrogram](#spectrogram) ·
[Encoder program](#encoder-program) ·
[Build](#build) ·
[Speed](#speed) ·
[Tests](#tests) ·
[License and credits](#license-and-credits)

## Quick start

You need a JDK, version 17 or later, and git. Gradle is downloaded by the first command that uses it.

```sh
git clone https://github.com/Ulterior/express8java
cd express8java
./gradlew installDist
build/install/express8java/bin/express8java-decode src/test/resources/recordings/240822_182015.wav 2
```

```
filename, index, message, sync, SNR, dr, freq, nap, qual
src/test/resources/recordings/240822_182015.wav, 0, UA3LID RW3DW KO84, 85.9, 4, 0.5, 908.9, 0, 1.00
src/test/resources/recordings/240822_182015.wav, 1, CQ G0FHM JO02, 26.4, 0, 0.5, 577.6, 0, 1.00
src/test/resources/recordings/240822_182015.wav, 2, F5OYA/P RX3VF R-09, 22.4, -10, 1.1, 1031.2, 0, 0.92
...
```

The `2` is the [depth](#depth). To find the most, add [`--extra-deep`](#--extra-deep):

```sh
build/install/express8java/bin/express8java-decode src/test/resources/recordings/240822_182015.wav 2 --extra-deep
```

In the Windows command prompt, write `gradlew installDist` and use `\` in the path of the program.

## Library

Put it into the Maven repository of your computer:

```sh
./gradlew publishToMavenLocal
```

and then use it in your own Gradle project:

```groovy
repositories {
    mavenLocal()
    mavenCentral()
}
dependencies {
    implementation 'io.github.ulterior:express8java:1.1.2'
}
```

```java
import io.github.ulterior.express8java.*;

Ft8Decoder decoder = new Ft8Decoder();                // keep it from slot to slot: it remembers callsigns

WavFile slot = WavFile.read(Path.of("slot.wav"));     // 12000 samples per second, mono, 16-bit
for (Ft8Message m : decoder.decode(slot.samples(), new DecodeOptions().depth(DecodeDepth.NORMAL))) {
    System.out.printf("%d %.1f %.0f %s%n", m.snr(), m.timeOffset(), m.frequency(), m.text());
}

float[] audio = Ft8Encoder.encode("CQ G0ABC IO91", 1500, 48000);
Files.write(Path.of("cq.wav"), WavFile.create(48000, audio));
```

If you share a program that contains express8java, its [license](#license-and-credits) applies to the whole
program.

### `decoder.decode(samples, options)`

`samples` is one 15-second slot, from the slot boundary on (seconds 0, 15, 30 or 45): 12000 samples per second
as `short[]`, or as `float[]` from -1 to 1. A shorter recording is filled up with silence, and a longer one is cut.

| `DecodeOptions` | Default | Meaning |
|---|---|---|
| `depth` | `NORMAL` | `FAST`, `NORMAL` or `DEEP`: how hard to search, see [Depth](#depth) |
| `lowFrequency`, `highFrequency` | 200, 4000 | Band to search in Hz, for the lowest tone of a signal, from 100 to 4910 |
| `qsoFrequency` | 1500 | Signals within 10 Hz of this frequency are tried first |
| `extraDeep` | `false` | Decode weaker signals; takes longer and needs depth `NORMAL` or `DEEP`, see [below](#--extra-deep) |
| `apriori` | `false` | Use what is known about your contact, see below |
| `myCall`, `hisCall` | | Callsigns, for `apriori` |
| `qsoState` | `CALLING` | How far the contact has got, for `apriori` |

Each name is a method that sets the value and returns the options, so that calls can be chained. Without an argument
it returns the value.

`decode` returns a list of messages in the order they were decoded, at most 200:

| `Ft8Message` | Meaning |
|---|---|
| `text` | Decoded text |
| `snr` | Signal-to-noise ratio in dB in 2500 Hz bandwidth, not below -24 |
| `timeOffset` | Start time in seconds relative to the nominal start, which is 0.5 s into the slot |
| `frequency` | Frequency of the lowest tone in Hz |
| `sync` | Strength of the synchronisation tones relative to the noise |
| `quality` | Near 1 is a clean decode, near 0 or negative is marginal and more likely false |
| `aprioriType` | Type of a-priori information used, 0 if none |

One decoder can only decode one recording at a time. To decode several at once, use a decoder for each. See also
[Threads](#threads).

### Known callsigns (`apriori`)

When you wait for an answer, most of the next message is known already. With `apriori` the decoder uses that to
find weaker signals near `qsoFrequency`. In a test with 240 signals at -22.5 dB it decoded 138 instead of 5, and
together with `extraDeep` 215 instead of 94.

```java
decoder.decode(samples, new DecodeOptions().apriori(true).myCall("LY1H").hisCall("K1ABC").qsoFrequency(1210).qsoState(QsoState.ROGER_REPORT));
```

| `QsoState` | It looks for |
|---|---|
| `CALLING` | `CQ`, and messages to you |
| `REPLYING`, `REPORT` | messages to you, and those from the other station |
| `ROGER_REPORT`, `ROGERS` | messages from the other station, and exactly `RRR`, `73` and `RR73` |
| `SIGNOFF` | messages from the other station, `CQ`, and messages to you |

### Other members

| Member | Does |
|---|---|
| `Ft8Encoder.encode(message, frequency, sampleRate)` | The audio of a message: 12.64 s, from -1 to 1. Start it 0.5 s after the slot boundary. |
| `Ft8Encoder.tones(message)` | The 79 tones, 0 to 7 |
| `WavFile.read(path)`, `WavFile.parse(bytes)` | Reads a mono 16-bit WAV file |
| `WavFile.create(sampleRate, channels...)` | Makes the bytes of a 16-bit WAV file, one array per channel |
| `Spectrogram.draw(samples, messages, decoder.sync(), options)` | A [picture](#spectrogram), if there is anything to draw; `toPng()` makes a PNG file of it |
| `decoder.callsigns().toString()`, `.load(text)` | Save and load the [callsigns](#hashed-callsigns) |

`encode` and `tones` throw an `Ft8MessageException` if FT8 cannot send the text exactly. Its `sent()` is what a
receiver would show.

## Threads

The decoder uses 4 threads, or fewer if the computer has fewer processors. The number only changes the speed: the
messages are always the same. To set another one:

| Where | How |
|---|---|
| Library | `new Ft8Decoder(2)` |
| Decoder program | `--threads 2` |
| Decoder program, for all runs | `FT8_NTHREADS=2` in the environment. `--threads` takes precedence. |

One of the threads is the one that calls `decode`. The others come from the common pool of the JVM, so there is
nothing to close, and never more of them work than the computer has processors. When you decode several recordings at
once, one thread for each decoder is usually best.

## Decoder program

```
express8java-decode <wav> [depth] [hashtable_file] [--png[=FILE]] [--extra-deep] [--threads N]
```

| Argument | Default | Meaning |
|---|---|---|
| `<wav>` | required | Recording to decode: mono, 16-bit, 12000 samples per second |
| `depth` | 1, or 2 with `--extra-deep` | 1, 2 or 3: how hard to search, see [Depth](#depth) |
| `hashtable_file` | none | Remembers callsigns between runs, see [Hashed callsigns](#hashed-callsigns) |
| `--png` | off | Draw a [spectrogram](#spectrogram) next to the WAV, with the extension `.png` |
| `--png=FILE` | off | Draw it to `FILE` |
| `--extra-deep` | off | Decode weaker signals; takes longer, see [below](#--extra-deep) |
| `--threads N` | 4 | Number of [threads](#threads) |

The `--` options can stand anywhere. The others go by position, so to give a callsign file you must also give
the depth. **The default depth of the program is 1 (`FAST`), that of the library is `NORMAL`.**

One line per message goes to standard output, after a header line. The columns are the members of `Ft8Message`;
`dr` is `timeOffset`, `nap` is `aprioriType` and `qual` is `quality`. At most 128 messages are printed. The line
`elapsed ...` and all error messages go to standard error.

### Depth

| Depth | How it works | Decodes in the 54 test recordings | 1 thread | 4 threads |
|---|---|---|---|---|
| 1, `FAST` | One stage, basic error correction | 353 | 71 ms | 38 ms |
| 2, `NORMAL` | Three stages, stronger error correction | 417 | 132 ms | 74 ms |
| 3, `DEEP` | As 2, but also tries weaker candidates and harder error correction | 429 | 221 ms | 123 ms |
| 2 `--extra-deep` | As 2, and follows the phase of the signals, see [below](#--extra-deep) | 458 | 312 ms | 172 ms |
| 3 `--extra-deep` | As 3, follows the phase too, and searches one more round | 464 | 529 ms | 290 ms |

The times are averages per recording for a decoder that stays in memory, measured like those at the top.

### `--extra-deep`

Decodes signals that are about 1 dB weaker, and many more next to strong ones, but takes about 2.5 times as long. The
normal soft decisions compare tones within groups of up to 3 symbols. With this option the decoder follows the phase
and strength of a signal through all 79 symbols. It also refines the timing of the signals that it subtracts, and at
depth 3 it repeats the later stages once more, in another way, to find what is left.

Synthetic signals at depth 2, each decoded with and without the option:

| | Without | `--extra-deep` | Gain |
|---|---|---|---|
| Plain noise | 46.5% | 66.6% | +1.2 dB |
| Slow fading | 73.3% | 81.0% | +1.1 dB |
| Fast fading | 72.7% | 78.6% | +0.8 dB |
| Drift up to ±2 Hz | 58.9% | 69.3% | +0.8 dB |
| Noise pulses | 69.8% | 79.1% | +1.3 dB |
| Next to a strong signal | 65.2% | 79.2% | – |
| Busy band | 69.1% | 75.3% | – |

- In the 54 test recordings it finds 42 more messages at depth 2 and loses 1. At depth 3 it finds 35 more and loses
  none.
- It works at depth 2 and 3. If you give no depth, the program uses depth 2.
- It can lose a signal that the normal decoder finds, but that is rare: of 37,244 synthetic signals it gained 4,085 and
  lost 36.
- False decodes in 2,550 synthetic recordings: 9 at depth 2 instead of 3, and 13 at depth 3 instead of 9. In 6,000
  recordings of noise alone there were none.
- `--refine-fix` of version 1.0 (`refineFix` in the library) still works by itself. It is the last part of
  `--extra-deep` at depth 3.

The synthetic signals were measured with the C version, which gives the same results in all 54 test recordings. Its
[OPTIMIZATIONS.md](https://github.com/Ulterior/express8c/blob/main/OPTIMIZATIONS.md#extra-deep-decoding) has the method
and all measurements.

### Hashed callsigns

FT8 shortens some callsigns to a hash. The decoder can show such a callsign only if it has heard it in full before:
`<...>` is not known, `<IK8HEQ>` was recognised. To remember callsigns from run to run, give a file name after the
depth and use the same file for each slot, in order of time. It is created if it does not exist, and has the same
format as in the C, C# and JavaScript versions.

### Exit codes

| Code | Meaning |
|---|---|
| 0 | Decoded, even if no message was found, or the picture or callsign file could not be written |
| 1 | The WAV file cannot be opened or has the wrong format |
| 2 | No arguments, an unknown option, or a wrong depth or number of threads |

## Spectrogram

Frequency runs from left to right and time from top to bottom. Each message has a box around its signal and a label
with its index and text. The white curve at the bottom is the synchronisation strength at each frequency, and the
dotted line is the threshold for trying to decode.

| `SpectrogramOptions` | Environment variable | Default | Meaning |
|---|---|---|---|
| | `FT8_SPECTROGRAM` | | File name. Same as `--png=FILE`, and takes precedence over it. |
| `lowFrequency`, `highFrequency` | `FT8_SPEC_FMIN`, `FT8_SPEC_FMAX` | 0, 4000 | Frequency range in Hz, up to 6000. One pixel is 3.125 Hz. |
| `darkest`, `brightest` | `FT8_SPEC_MIN`, `FT8_SPEC_MAX` | -8, 24 | Levels in dB, relative to the noise, of the darkest and brightest colour |
| `rowPixels` | `FT8_SPEC_ROWPX` | 2 | Height in pixels of each 0.04 s, 1 to 8 |
| `evenOut` | `FT8_SPEC_FLATTIME` | off | Evens out level changes over time, such as noise bursts |
| `boxes`, `labels` | `FT8_SPEC_BOX`, `FT8_SPEC_LABELS` | on | Boxes and labels. `FT8_SPEC_MARKS=0` hides both. |
| `syncCurve` | `FT8_SPEC_SYNC` | on | The curve at the bottom |
| `syncMaximum`, `syncHeight` | `FT8_SPEC_SYNCMAX`, `FT8_SPEC_SYNCH` | 6, 90 | Value at the top of the curve, and its height in pixels |
| `ruler` | `FT8_SPEC_RULER` | on | The frequency scale |
| | `FT8_SPEC_DEBUG` | | File for a table of levels: column, Hz, noise, mean, maximum |

For on and off in the environment, use 1 and 0.

## Encoder program

`ft8` writes one message, and `multift8` writes many at different frequencies:

```
express8java-encode ft8      [options] <out.wav> <message>
express8java-encode multift8 [options] <out.wav> <messages.txt>
```

| Option | Default | Meaning |
|---|---|---|
| `-r`, `--sample-rate N` | 48000 | 12000 or 48000. Use 12000 for the decoder program. |
| `-b`, `--baseband F` | 1500, `multift8`: 235 | Frequency of the lowest tone in Hz, at least 51 |
| `--speedup N` | 1 | `ft8` only: plays N times as fast |
| `-c`, `--single-channel` | off | `multift8` only: all messages in one channel. Without it, each has its own. |
| `--spacing N` | 55 | `multift8` only: Hz from one message to the next |
| `-v`, `--verbose` | off | Report what is done |

`-` stands for standard output or input. An existing file is never overwritten.

| Exit code | Meaning |
|---|---|
| 0 | The file was written |
| 1, 2 | Wrong options or arguments, or the output file exists already |
| 51 | FT8 cannot send the message exactly |
| 60, 70 | The output cannot be written, the input cannot be read |
| 255 | No messages, or more than 254 |

## Build

`./gradlew build` runs the tests and makes:

| File | What it is |
|---|---|
| `build/libs/express8java-1.1.2-all.jar` | Both programs and all they need in one file: `java -jar express8java-1.1.2-all.jar decode slot.wav 2`, and `encode ...` |
| `build/distributions/express8java-1.1.2.zip`, `.tar` | Both programs with start scripts for Windows, Linux and macOS |
| `build/libs/express8java-1.1.2.jar`, `-sources.jar`, `-javadoc.jar` | The library, which needs [JTransforms](https://github.com/wendykierp/JTransforms) 3.2 |

## Speed

The table at the top compares the versions.

The first slots after the start take longer, because the JVM compiles the code while it runs. A run of the decoder
program for one recording takes 0.35 to 0.55 s in all, or about 1 s with `--extra-deep`. Its start scripts switch off the last stage of the JVM's compiler,
which only pays off in programs that run longer; with `java -jar`, add `-XX:TieredStopAtLevel=1` for the same effect.

## Tests

```sh
./gradlew test
```

The 54 recordings are decoded at each depth, with and without `--extra-deep` and `--refine-fix`, and compared with the output of express8c 1.2.1.
The messages, SNR, times and frequencies are the same. One of the sync strengths differs in the last digit.
Other tests cover every form of message, the programs and their exit codes. Tested on Linux x64 with Java 17, 21 and 25.

## License and credits

Copyright (C) 2026 Leo, LY1H. License: [GPL v3](LICENSE), without any warranty.

express8java is based on [express8c](https://github.com/Ulterior/express8c), which is based on
[express8](https://codeberg.org/hydrogen18/express8) by Eric Urban and, through it, on
[WSJT-X](https://wsjt.sourceforge.io) by Joe Taylor, K1JT, and the WSJT Development Group. The Fourier transforms are
those of [JTransforms](https://github.com/wendykierp/JTransforms) by Piotr Wendykier. Copies and modified versions must
keep the credits in [NOTICE](NOTICE).
