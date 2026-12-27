# FirestarCzek 1.2

Plugin do wypisywania bankowych czekow powiazanych z Vault. Gracz wpisuje
`/czek <kwota>` (np. `/czek 10k`), pieniadze schodza mu z konta, a w zamian
dostaje papierowy "czek" - przedmiot, ktory mozna wrzucic do skrzynki,
dac innemu graczowi albo zrealizowac (PPM) zamieniajac z powrotem na kase.

## Wymagania na serwerze

1. **Spigot albo Paper 1.21+**
2. **Vault** - https://www.spigotmc.org/resources/vault.34315/
3. **Dowolny plugin ekonomii obslugujacy Vault**, np. EssentialsX. Bez niego
   komenda zawsze zwroci "Brak pluginu ekonomii pod Vault!" - to NIE jest
   blad tego pluginu, tylko brak banku pod spodem.

Bez punktu 2 i 3 ten (ani zaden inny) plugin czekowy nie zadziala - Vault
jest tylko "mostkiem" do ekonomii, a to EssentialsX/CMI/itp. faktycznie
trzyma saldo graczy.

## Budowanie

Masz zainstalowany JDK 21 i Maven, potem w folderze projektu:

```
mvn clean package
```

Gotowy plik wyladuje w `target/FirestarCzek-1.2.jar`. Wrzuc go do `plugins/`
na serwerze obok Vault i pluginu ekonomii, zrestartuj serwer.

## Co naprawiono wzgledem oryginalnego FirestarCzek-1_1.jar

- Jesli `czeki.yml` sie uszkodzi, plugin **najpierw probuje wczytac kopie
  zapasowa `czeki.yml.bak`** zamiast od razu sie wylaczac - mniejsze ryzyko
  utraty niezrealizowanych czekow po awarii serwera.
- Jesli zapis po realizacji czeku z jakiegos powodu zawiedzie, wpis w pliku
  jest przywracany, zeby czek nie "zniknal" bez wyplaty.
- Caly kod jest w jednym, czytelnym pliku zrodlowym (ten sam branding
  "FIRESTAR.PL Bank" w opisie przedmiotu, te same limity 1k-100k).

## Ochrona przed oszustwami (zachowana z oryginalu)

- Czeku nie da sie wrzucic do stolu craftingu (wynik craftu jest blokowany).
- Blok Crafter (1.21) odmawia craftowania, jesli w jego ekwipunku jest czek.
- Czeku nie da sie uzyc w handlu z Wedrownym Kupcem ani na stole kartografa.
- Kazdy czek ma unikalny UUID zapisany w `czeki.yml` - po realizacji wpis
  jest kasowany, wiec skopiowanie/zduplikowanie przedmiotu (np. komenda
  administracyjna `/give`) nie podwaja wartosci - drugi egzemplarz po
  kliknieciu dostanie komunikat "Ten czek zostal juz zrealizowany!".
