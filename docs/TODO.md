# To-do ChargerCheck Local

De nummers verwijzen naar de voorstellen uit de chat. Status: open, tenzij afgevinkt.

## Updateknop

- [ ] **Updateknop** (gekozen: A, met internetpermissie)
  - Vergelijkt de eigen versie met de nieuwste release van `davyjoos-cmyk/chargercheck-local`,
    downloadt de APK en opent de installatie.
  - Enkel verbinding met GitHub als de gebruiker op de knop tikt.
  - Permissies: `INTERNET` en `REQUEST_INSTALL_PACKAGES`.

## Meten

- [ ] 41 Interne weerstand van de batterij schatten
- [ ] 44 Tijd tot 80 % naast tijd tot vol
- [ ] 45 Snelste moment van de laadbeurt tonen
- [ ] 47 Verbruik met scherm aan en uit apart (service)
- [ ] 48 Nachtverbruik zonder lader (service)
- [ ] 50 Meting drie keer herhalen en middelen

## Laders en kabels

- [ ] 51 Vaste lijst van laders, kiezen in plaats van typen (eerst: 54, 55 en 56 bouwen hierop)
- [ ] 53 Powerbanktest: hoeveel mAh levert hij echt?
- [ ] 54 Poorten van een lader vergelijken
- [ ] 55 Autolader als eigen categorie
- [ ] 56 Beste combinatie van lader en kabel tonen
- [ ] 59 Waarschuwen bij vergelijken met te verschillend batterijniveau
- [ ] 60 Staafjes in de vergelijking

## Batterijgezondheid

- [ ] 62 Gezondheidsscore met uitleg (na 63, 65 en 66: die leveren de gegevens)
- [ ] 63 Tijd boven 40 °C per maand
- [ ] 65 Diepe ontladingen tellen (service)
- [ ] 66 Geleide capaciteitstest van 20 naar 100 %
- [ ] 68 Tips op basis van eigen laadgedrag

## Logboek

- [ ] 72 Langste, snelste en warmste beurt
- [ ] 73 Kalender met laadbeurten
- [ ] 74 Temperatuurlijn in de laadcurve
- [ ] 76 Meer dan 100 beurten bewaren

## Scherm en gebruik

- [ ] 84 Grafiek van 1, 5, 15 of 60 minuten
- [ ] 85 Tikken op de grafiek voor de exacte waarde
- [ ] 86 Watt en mA samen in een grafiek
- [ ] 89 Uitleg per waarde bij aantikken

## Aandachtspunt

47, 48 en 65 meten zonder lader. De service doet dat nu niet; dan zo weinig mogelijk meten
(bv. bij schermwissel en verandering van batterijniveau) en geen wakelock gebruiken.
