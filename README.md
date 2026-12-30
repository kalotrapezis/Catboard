<h1 align="center">Catboard</h1>

<p align="center"><b>A Greek and English keyboard for Android, with voice typing that writes what you meant.</b><br>
Suggestions and autocorrect on the phone; voice and AI through your own Mistral key; a private mode that sends nothing.</p>

![Catboard typing Greek, with its clipboard](Assets/cards/card-keyboard.jpg)

## What Catboard does for you

- **Greek and English in one keyboard.** Each word is checked against its own language's dictionary, so you can mix the
  two in one sentence. The 🌐 key, or Ctrl+Space on a hardware keyboard, switches the layout; a long press on 🌐
  picks another keyboard app.
- **Suggestions that fix accents.** Type *καλημερα* and get *καλημέρα*. Completions come from 50 000 common words in
  each language. Space puts the likely word in, and backspace right after puts back what you typed. Words you keep
  rank higher and are never corrected again. Two spaces put in a full stop.
- **Swipe to write.** Slide a finger from letter to letter and lift: the word goes in with its accents and a space before
  it. The strip offers the next two guesses, and backspace right after takes the whole word back. It uses the same words
  on the phone as the suggestions.
- **Voice typing that writes properly.** Tap the mic and speak. Mistral's Voxtral hears you live, and each phrase is
  then corrected for punctuation, accents and names before it goes into the field. A long press opens the voice panel.
  Without a key, a switch in the settings uses Android's own speech recognizer instead; its text goes in as heard.
- **The cat.** Select text and tap the cat to have it rewritten as you ask, or tap it and say what to write. *AI fix*
  tidies what you dictated.
- **Remembers fields, not just words.** Web addresses, each app's searches, names and emails are offered again from the
  first letter, on the phone, without asking Mistral.
- **Clipboard and emoji** in the keyboard's place. Long-press a copied text to pin it.
- **A small floating keyboard** (a setting), as wide as a phone's, over the app on a tablet. Drag it by the bar under it.
- **With a hardware keyboard**, a small floating bar takes the keyboard's place: suggestions, punctuation, the mic and
  the cat, docked at the bottom or on a side. Its keyboard button brings the on-screen keyboard back.

## History you control

![The history page and its search](Assets/cards/card-history.jpg)

Settings › **History** lists what Catboard keeps: copied texts, web addresses, searches, names and emails. Each has ×
to forget it. The search button at the bottom right opens a search bar to find one fast.

## Private when you want

![Private mode: the lock lit](Assets/cards/card-private.jpg)

The 🔒 key makes Catboard a plain keyboard: no suggestions, nothing learnt, nothing kept, nothing sent. A browser's
private tab turns it on by itself, for that tab only, when the browser asks keyboards not to learn (Tetra's private
tabs do, address bar included).

**What goes to Mistral, and when.** Only with your own API key, never in private mode and never from a password field:

- the sound while the mic is on;
- the phrase heard, with the text before the cursor, to correct it;
- a request to the cat, with the selected text;
- if you turn on *Screen context* (an accessibility service), the visible text of the app you type in, so names and the
  topic come out right.

With Android's recognizer on, dictation sends nothing to Mistral. Android uses the language downloaded on the phone when
there is one; otherwise the sound may go to the recognizer's maker, usually Google.

Suggestions, swiping, autocorrect, the clipboard and the history stay on the phone.

## Install

Catboard is built from source for now.

1. Build with JDK 17 and the Android SDK:

   ```bash
   ./gradlew assembleDebug
   ```

2. Install `app/build/outputs/apk/debug/app-debug.apk`.
3. Open Catboard, then tap **1. Turn Catboard on** and **2. Choose Catboard**.
4. For voice and the cat, paste a [Mistral API key](https://console.mistral.ai/) and allow the microphone.

Android 10 or newer.

## Built with

- **Hunspell dictionaries.** Greek: [elspell](http://elspell.math.upatras.gr), MPL 1.1 / GPL 2.0 / LGPL 2.1.
  English: [SCOWL](http://wordlist.sourceforge.net).
- **Word frequencies** from [hermitdave/FrequencyWords](https://github.com/hermitdave/FrequencyWords) (OpenSubtitles
  2018), CC BY-SA 4.0.
- **[Mistral](https://mistral.ai)**: Voxtral for live transcription, and its chat models for correction and the cat.
- Built with a lot of help from **[Claude Code](https://claude.com/claude-code)** (Anthropic).

Screenshots use invented sample data.
