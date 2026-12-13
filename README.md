# Duo Editor • beta 4

Mod independent pentru Geometry Dash 2.2091, Geode 6.0.0, Windows x64 și Android 32/64. Nu necesită Editor Collab. Folosește copii de test și prieteni de încredere.

## Pornire pe Wi-Fi privat

1. Dezarhivează proiectul pe un PC cu Python 3.9 sau mai recent. Pornește Start-LAN.bat. Lasă fereastra deschisă. Dacă Windows întreabă, permite accesul doar pe rețele private.
2. Instalează același fișier mbmb709.duo-editor.geode pe fiecare dispozitiv în folderul mods al Geode. Repornește jocul. Pentru test, dezactivează celelalte moduri de colaborare.
3. În setările Duo Editor, la Server URL pune pe toate dispozitivele adresa IPv4 a adaptorului Wi-Fi al PC-ului, de exemplu `http://192.168.1.20:8787`, fără bară la final. Adresa 127.0.0.1 funcționează numai pe PC-ul care rulează serverul.
4. Gazda lasă Join code gol, deschide copia nivelului în editor și apasă Duo în centru sus, sub bara orizontală. Trimite prietenului codul afișat, format din 10 caractere.
5. Prietenul introduce codul la Join code, deschide un nivel nou gol și apasă Duo. Așteaptă să apară obiectele. La mesajul Deselect, deselectează obiectele pentru a continua sincronizarea.
6. Verificați cu câte un bloc simplu plasat pe rând de fiecare. La final, deselectați tot, așteptați câteva secunde, apăsați pe cod pentru deconectare și salvați local. Opriți serverul cu Ctrl+C.

## Limite

- Protocol HTTP pentru rețeaua locală. Nu expune portul la internet. Oricine are acces la server și cod poate edita. Nu există conturi sau moderare. Folosește un server și colegi de încredere.
- Camerele se păstrează în RAM și expiră după 30 de minute de inactivitate. La oprire se pierd. După o deconectare, intră din alt nivel gol sau creează o cameră nouă de pe copia salvată.
- Cel mult 100.000 de obiecte, 1.000.000 de operații și 128 MiB de istoric per cameră. Transfer de maximum 64 MiB pe cerere. Verificare la circa 3 secunde peste 20.000 de obiecte, altfel la o secundă. Nu edita în timpul importului în loturi de 500 de obiecte. Nu sunt sincronizate muzica, culorile globale, configurația nivelului sau cursoarele. Folosiți aceleași setări inițiale.
- Modificarea unui obiect se transmite ca ștergere și adăugare. Evitați să modificați simultan același obiect, deoarece pot apărea duplicate. Ștergerile la distanță golesc istoricul Undo/Redo. Opriți sincronizarea înainte de playtest. Nu folosiți pe singura copie a unui nivel.
- Beta netestată în joc. Dacă nu se conectează, verificați IPv4, portul 8787, rețeaua privată și izolarea clienților pe Wi-Fi.

## Test server

Rulează python server.py pe PC și apoi python test.py într-un al doilea terminal. Testele folosesc localhost, fără joc. Pentru compilare vezi .github/workflows/duo.yml.
