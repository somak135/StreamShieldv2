# Ask about a video

Ask answers questions about the video you are watching, like the Ask button in the YouTube app.
It can summarize a video, quiz you on it, make flashcards from it, or answer your own questions.
Answers mention times in the video ("at 2:43"), and you can tap a time to jump there.

Ask uses Google's Gemini with a key of your own. The key is free, takes about two minutes to
make, and you won't pay anything to use it. Ask is off until you turn it on.

What you need:

- A Google account, to make the key. FTATube itself still has no sign-in.
- An internet connection while you ask.

## Get a free Gemini key

You can do this on your phone or on a computer.

1. In FTATube, open **You**, tap the gear at the top right (Settings), then tap **Ask**.
2. Turn on **Ask about videos**.
3. Tap **Get a free key**. Google AI Studio opens in your browser at
   [aistudio.google.com/apikey](https://aistudio.google.com/apikey).
4. Sign in with your Google account. The first time, Google asks you to accept its terms; it
   then makes a project for your keys by itself.
5. Tap **Create API key**. If Google asks which project the key is for, pick the one it
   suggests.
6. Google shows the new key. Tap its **Copy** button.

Keys made since May 2026 start with `AQ.`. Older keys start with `AIza`. Both work.

Treat the key like a password: anyone who has it can use your free Gemini allowance. Paste it
only into FTATube.

## Add the key to FTATube

1. Go back to FTATube. You are still on **Settings** → **Ask**.
2. Tap the **Gemini API key** box (it says "Paste your key"), then paste the key.
3. Tap **Save key**. The app checks the key right away and shows **Checking…**.
4. When it says **Key works · using** and a model's name, Ask is ready.

A key made in the last minute may not work yet. The app then says "New keys take up to a minute
to work. Checking again…" and tries again for about a minute.

After saving, the box is labelled **Gemini key (saved)** and the key itself is hidden. **Check
key** checks it again at any time.

FTATube picks the Gemini model for you, and changes it when Google adds or retires models.
There is no model setting.

## Choose the answer language

Answers and suggested questions are in English unless you change it:

1. On **Settings** → **Ask**, tap **Language**.
2. Pick a language from the list.

Ask then writes in that language whatever language the video is in. To get one answer in
another language, ask for it in the chat ("answer in French").

## Ask about a video

1. Open a video. Under it, in the row with Like and Share, there is a star button (✦) right
   after **Share**.
2. Tap the star. The **Ask about this video** panel opens below the video.
3. Tap a suggestion: **Summarize the video**, **Quiz me**, **Learn with flashcards**, or one of
   the three questions written for this video. Or type your own question in **Ask a
   question...** and tap the send arrow.
4. The answer appears under a star. Tap any time in it to jump to that point of the video.
5. Under an answer, follow-up questions scroll sideways. Tap one to ask it.

Close the panel with the cross at its top or with Back. Tapping the star again brings back what
you asked about that video.

The star is on YouTube video pages only. YouTube Music songs, Shorts, downloads and the
picture-in-picture window have no Ask.

AI can make mistakes, so check anything that matters against the video itself.

## What is sent, and what it costs

When you ask about a video, FTATube sends these to Google's Gemini, with your key:

- your question;
- the video's title, channel and description;
- the video's captions, when it has them. When it has none, the app sends the video's link
  instead and Gemini watches the video, which takes longer.

Nothing from your history, subscriptions or the rest of your library is sent. To choose a model,
the app also reads Google's public Gemini price list, without your key.

You won't pay anything. The key is free, and Google charges only if you set up billing for it in
Google AI Studio yourself. FTATube never asks for a card and cannot turn billing on.

How much you can ask for free is up to Google. It sets the free limits per model, changes them
from time to time and does not promise exact numbers, so the app cannot tell you how many
questions you have left. For everyday use it is usually plenty. The free models are also often
busy. When one is busy the app asks the next, so an answer can take a little longer. If you hit
one of Google's limits, the app says so, and you can try again later.

On the free tier, Google may use what you send, and the answers, to improve its products. People
at Google may read some of it; Google says it first separates it from your account and key. The
details are in Google's [Gemini API terms](https://aistudio.google.com/docs/terms), under
"Unpaid Services". Keep that in mind before typing anything private into Ask.

Your key is kept on this phone only. It is not in the app's backups or in Android's backup of
your phone, and the app never writes it to its logs. On **Settings** → **Ask**, the **Learn
more** link under "Your questions and the video's details go to Google" sums this up.

## Remove the key or turn Ask off

- To stop using Ask for a while, turn off **Ask about videos**. The star disappears and nothing
  is sent. Your key stays saved for when you turn it on again.
- To delete the key from the phone, tap **Remove key** on **Settings** → **Ask**.
- To make the key useless everywhere, also delete it in Google AI Studio: open
  [aistudio.google.com/apikey](https://aistudio.google.com/apikey) and delete it from the list.

## If something goes wrong

- If there is no star under the video, check that **Ask about videos** is on. The star shows
  only on YouTube video pages, not on songs or Shorts. It also does not appear when YouTube's page
  is in a language other than English, which happens when your phone is set to another language.
- If the panel says "Add your Gemini key", Ask is on but no key is saved. Tap **Open Settings**
  and follow [Add the key to FTATube](#add-the-key-to-ftatube).
- If Settings says "Key not accepted. Copy it again with Google AI Studio's Copy button.", the
  key was not copied whole, or it was deleted. Copy it again with Google's **Copy** button
  (selecting the text by hand often misses a character), paste it and tap **Save key**. If it
  still fails, make a new key.
- "Google hasn't accepted your Gemini key" right after you made the key means Google has not
  switched it on yet. Wait a minute and ask again.
- "Gemini is busy right now. Try again in a moment." means every free model was busy at once.
  Tap **Try again** after a few seconds.
- "Gemini's free limit is reached for now. Try again a little later." means the free models hit
  one of Google's limits. Some clear within a minute and the daily ones once a day: try again in
  a minute, and later if it still says so.
- "Gemini isn't available for this key or this video." means Google refused this request. Try
  another question or another video.
- "No connection. Try again when you're online." means the phone is offline.
- Slow answers, or answers that miss what was said, usually mean the video has no captions and
  Gemini watched it instead. **Settings** → **Diagnostics** → **Ask: last answers** shows whether
  captions were used and which models answered. Include it if you
  [report a problem](https://github.com/somak135/StreamShieldv2/issues/new/choose).
