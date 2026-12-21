# Kim & Jane's Cheesy Movie Database

A Fire TV app with Christmas movies and feel-good romance movies only, drawn from your IPTV subscriptions
(on demand and live TV). It's built on the Empire TV code (player, accounts, Trakt, phone setup,
backup, speed test, problem log) but it's a separate app. It installs next to Empire TV and doesn't replace it.

## Install on the Fire TV
1. Fire TV: Settings → My Fire TV → Developer options → Install unknown apps → turn on for **Downloader**.
2. Install the free **Downloader** app from the Amazon Appstore.
3. In Downloader, enter this address, install, then open **Kim & Jane's Cheesy Movies**:
   `https://github.com/jehcooper/christmas-romance-iptv-app/releases/latest/download/CheesyMovies.apk`

Every push to `main` builds a new `CheesyMovies.apk` under **Releases**, and the address above always points
to the newest one. Updates install over the old version and keep all settings.

## First-time setup (best done from a phone: Settings → Set up from your phone)
1. **IPTV accounts:** add the live and on-demand subscriptions.
2. **Movie & series info:** add a TMDB key. The app uses it to tell which movies are Christmas or romance.
3. **Trakt:** add this app's own Trakt Client ID, then Connect Trakt with Kim & Jane's account.
4. **Settings PIN:** set one so nothing is changed by accident.

The first time, the app downloads its Christmas & Romance movie list from TMDB (a few minutes) and then checks
your library and the TV guide against it.

## What counts
- **Christmas:** TMDB keywords such as christmas, christmas eve and santa claus. Christmas horror is left out (you can change this in Settings → Rules).
- **Romance (feel-good only):** TMDB genre Romance plus Comedy, TV Movie or Family. Never horror, war,
  thriller, crime or mystery, so sad dramas and Lifetime thrillers stay out (thrillers can be switched on).
- **Live TV:** only US, Canada and UK channels, and only films (programmes of 65 minutes or more). A film
  that's also on demand is left out of the TV rows.
- **Watched:** an on-demand film counts when it ends. A live TV film counts after 75% of its real running time (changeable).
