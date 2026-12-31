# To-do ChargerCheck Local

De nummers verwijzen naar de voorstellen uit de chat. Status: open, tenzij afgevinkt.

## Fouten en verbeteringen (open)

- [ ] **Logboek ververst niet na het kiezen van een lader.**
  De wijziging wordt bewaard, maar `LogPage.update()` bouwt de lijst enkel opnieuw op als aantal, dag of maand
  wijzigt. Lijst vernieuwen na een wijziging in `SessionDialog`, en controleren in de emulator.
- [ ] **Laderherkenning verbeteren.**
  - Vergelijkt nu het gemiddelde vermogen van een hele beurt met dat van de eerste minuut van een nieuwe beurt.
    Beter: het vermogen bij hetzelfde batterijpercentage, uit de laadcurve.
  - Geen poging vanaf 80 %.
  - In de lijst tonen of de lader gekozen of vermoed is, en eerdere beurten zonder lader achteraf herkennen.
- [ ] **Nakijken: geladen mAh lijkt te laag bij snelladen (13T Pro).**
  Logboek van 31/12/2026: 10 naar 72 % = 1958 mAh (32 mAh per %), 46 naar 59 % = 430 mAh (33 mAh per %),
  50 naar 80 % = 1080 mAh (36 mAh per %). Bij 5000 mAh hoort ongeveer 50 mAh per %.
  80 naar 100 % in 7 u 48 = 1305 mAh (65 mAh per %) is net te hoog.
  Vergelijken met de ladingsteller; tot dan zijn capaciteit, slijtage en gezondheidsscore niet betrouwbaar.

## Live grafieken (open)

Eén grafiekkaart op Live waarin je van grafiek wisselt, niet alles onder elkaar.

- [ ] 151 Temperatuur over de tijd, met zones op 40 en 45 °C
- [ ] 152 Batterijniveau met voorspelling: stippellijn tot 80 %, 100 % of leeg
- [ ] 153 Huidige laadcurve over je gemiddelde curve (vraagt enkele beurten in het logboek)
- [ ] 154 Deze beurt live over een eerdere beurt met een andere lader (idem)
- [ ] 157 Wattmeter met naald en een streepje op de piek
- [ ] 159 Ring rond het percentage: kleur volgens snelheid, resterende tijd in het midden
- [ ] 166 Volledig scherm, liggend, met grote cijfers

## Updateknop

- [x] **Updateknop** (gekozen: A, met internetpermissie)
  - Vergelijkt de eigen versie met de nieuwste release van `davyjoos-cmyk/chargercheck-local`,
    downloadt de APK en opent de installatie.
  - Enkel verbinding met GitHub als de gebruiker op de knop tikt.
  - Permissies: `INTERNET` en `REQUEST_INSTALL_PACKAGES`.

## Meten

- [x] 41 Interne weerstand van de batterij schatten
- [x] 44 Tijd tot 80 % naast tijd tot vol
- [x] 45 Snelste moment van de laadbeurt tonen
- [x] 47 Verbruik met scherm aan en uit apart (service)
- [x] 48 Nachtverbruik zonder lader (service)
- [x] 50 Meting drie keer herhalen en middelen

## Laders en kabels

- [x] 51 Vaste lijst van laders, kiezen in plaats van typen (eerst: 54, 55 en 56 bouwen hierop)
- [x] 53 Powerbanktest: hoeveel mAh levert hij echt?
- [x] 54 Poorten van een lader vergelijken
- [x] 55 Autolader als eigen categorie
- [x] 56 Beste combinatie van lader en kabel tonen
- [x] 59 Waarschuwen bij vergelijken met te verschillend batterijniveau
- [x] 60 Staafjes in de vergelijking

## Batterijgezondheid

- [x] 62 Gezondheidsscore met uitleg (na 63, 65 en 66: die leveren de gegevens)
- [x] 63 Tijd boven 40 °C per maand
- [x] 65 Diepe ontladingen tellen (service)
- [x] 66 Geleide capaciteitstest van 20 naar 100 %
- [x] 68 Tips op basis van eigen laadgedrag

## Logboek

- [x] 72 Langste, snelste en warmste beurt
- [x] 73 Kalender met laadbeurten
- [x] 74 Temperatuurlijn in de laadcurve
- [x] 76 Meer dan 100 beurten bewaren

## Scherm en gebruik

- [x] 84 Grafiek van 1, 5, 15 of 60 minuten
- [x] 85 Tikken op de grafiek voor de exacte waarde
- [x] 86 Watt en mA samen in een grafiek
- [x] 89 Uitleg per waarde bij aantikken

## Derde ronde

- [x] 91 Lader herkennen aan zijn vingerafdruk
- [x] 92 Uitleg waarom het traag laadt
- [x] 93 Herkennen dat warmte het laden afremt
- [x] 94 Tijdstip waarop 80 % bereikt is
- [x] 95 Batterijniveau na 15 minuten
- [x] 97 Laadritme
- [x] 99 Zekerheid bij elke schatting
- [x] 101 Hoesjestest
- [x] 105 Wifi tegenover mobiele data
- [x] 106 Zaklamptest
- [x] 107 Stekkertest
- [x] 108 Afkoeltest
- [x] 109 Processor onder belasting
- [x] 121 Laadkosten per jaar
- [x] 131 Laadbeurt afspelen
- [x] 132 Jaaroverzicht als afbeelding
- [x] 133 Records
- [x] 146 Onderbrekingen van de logservice tonen
- [x] 150 Zelftest

Alles hierboven zit in versie 1.2.

## Aandachtspunt

47, 48 en 65 meten zonder lader. De service doet dat nu niet; dan zo weinig mogelijk meten
(bv. bij schermwissel en verandering van batterijniveau) en geen wakelock gebruiken.
