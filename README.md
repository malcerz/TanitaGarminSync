# TanitaGarminSync 0.4.2

Android: MyTANITA / Tanita RD-953 → Garmin Connect.

## Pobierz aplikację

**[Najnowsza wersja — GitHub Releases](https://github.com/malcerz/TanitaGarminSync/releases/latest)**

[Wszystkie wydania](https://github.com/malcerz/TanitaGarminSync/releases) · plik instalacyjny: `TanitaGarminSync.apk`.

## Co działa

- logowanie i pobranie CSV z `mytanita.eu`,
- parser 28 kolumn RD-953 + deduplikacja,
- pokazanie ostatniego pomiaru,
- logowanie Garmin przez stronę SSO (WebView) + DI OAuth2,
- tokeny Garmin i dane MyTANITA szyfrowane przez Android Keystore,
- generowanie FIT `weight_scale` i upload pełnego składu ciała do Garmin Connect,
- automatyczna synchronizacja w tle przez WorkManager,
- kontrola co 6 godzin, tylko gdy dostępna jest sieć,
- na zwykłym przebiegu wysyłany jest tylko najnowszy, jeszcze niewysłany pomiar,
- raz na 7 dni kontrola braków wyłącznie z ostatnich 7 dni,
- fingerprinty blokują ponowne wysłanie tych samych rekordów.

## Zachowanie przy aktualizacji z v0.2

Pierwsze włączenie automatycznej synchronizacji ustawia bieżący moment jako początek kontroli historii. Dzięki temu v0.3 **nie importuje automatycznie poprzedniego tygodnia**. Pierwszy przebieg sprawdza tylko najnowszy pomiar. Dopiero po 7 dniach wykonuje kontrolę brakujących rekordów z poprzednich 7 dni.

MyTANITA nie ma znanego publicznego endpointu `export-csv` z zakresem dat, więc serwer nadal zwraca CSV. Aplikacja ogranicza jednak logikę wysyłania do Garmin do najnowszego rekordu oraz 7-dniowego okna kontrolnego; nie wysyła całej historii.

## Kompilacja w VSCode / Windows

```powershell
.\build_debug.bat
```

Skrypt preferuje Jawę dołączoną do Android Studio:

```text
C:\Program Files\Android Studio\jbr
```

APK:

```text
app\build\outputs\apk\debug\TanitaGarminSync-debug.apk
```

Instalacja ADB:

```powershell
.\install_debug.bat
```

## Pierwsze uruchomienie v0.3

1. Wprowadź dane MyTANITA i pobierz pomiary.
2. Zostaw zaznaczone `Automatyczna synchronizacja`.
3. Zaloguj Garmin Connect.
4. Aplikacja zaplanuje pracę w tle; pierwszy przebieg nie cofnie się do starszych pomiarów.
5. Android WorkManager uruchamia zadania okresowo i nie gwarantuje dokładnej godziny — system może przesunąć wykonanie ze względu na oszczędzanie baterii.

## Ważne

Garmin Connect nie udostępnia zwykłego publicznego konsumenckiego API do tej synchronizacji. Logowanie korzysta z bieżącego przepływu SSO → DI OAuth2 i może wymagać zmian, jeśli Garmin zmieni mechanizm logowania.

Timestamp MyTANITA jest interpretowany jako `Europe/Warsaw`, a FIT zapisuje właściwy czas protokołu po konwersji.


## v0.4.0 — interfejs i aktualizacje

Material 3, jasny/ciemny motyw systemowy, ekran pomiaru, karty synchronizacji i ustawień, adaptacyjna ikona z wariantem monochromatycznym. Mechanizm MyTANITA/Garmin i harmonogram 6 h / 7 dni pozostają bez zmian.

Aktualizator sprawdza publiczne GitHub Releases podczas uruchomienia (maksymalnie raz na 24 h po udanym sprawdzeniu) lub na żądanie. Pobiera wyłącznie asset `TanitaGarminSync.apk` z nowszego stabilnego wydania. Sprawdza rozmiar, SHA-256 jeśli GitHub udostępni digest, nazwę pakietu, versionCode oraz certyfikat podpisu przed otwarciem systemowego instalatora. Android wymaga potwierdzenia użytkownika.

### Wydania podpisane

GitHub Actions kompiluje debug APK i testy. Dla main buduje i podpisuje także release APK, weryfikuje certyfikat i publikuje nowy tag `v<versionName>` jako stabilne wydanie z APK oraz SHA-256. Istniejących wydań nie nadpisuje. Ustaw sekrety repozytorium: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` (akceptowane są również odpowiedniki z prefiksem ANDROID_). Nie zmieniaj klucza między wydaniami; po zmianie klucza z debugowego na deweloperski może być konieczna jednorazowa reinstalacja. Zwiększaj versionCode i versionName przed każdym wydaniem.

## v0.4.1

Poprawki inicjalizacji widoków Material, ekran diagnostyczny i awaryjny interfejs bez utraty ustawień, odłożone sprawdzanie aktualizacji oraz wyłączenie przenoszenia zaszyfrowanych danych logowania na inne urządzenie (klucze Android Keystore pozostają lokalne). Przed publikacją podpisany APK musi przejść test uruchomienia na emulatorze Android 16 w obu motywach.

## v0.4.2

Naprawiono potwierdzony na emulatorze błąd startowy: `PhoneWindow.getInsetsController()` wywoływany przed utworzeniem `DecorView`. Wygląd pasków systemowych jest teraz ustawiany po instalacji widoku i jego podłączeniu do okna, zarówno na ekranie głównym, jak i w logowaniu Garmin. Test startu nadal blokuje publikację przy błędzie; pełny log diagnostyczny jest wypisywany w Actions.
