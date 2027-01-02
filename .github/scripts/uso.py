#!/usr/bin/env python3
"""Segundo robô: o jeito que o Fabricio usa (grade) e as regras dele.
Grade em todas as posições, batida em música de verdade, nada toca sozinho,
anterior/pausa pelo fone, notificação e silêncio dos avisos."""
import re, subprocess, sys, time
from PIL import Image, ImageChops, ImageStat
import robo
from robo import OUT, PKG, achar, abrir, centro, falhas, foto, log, nos, passo, sh, tamanho, tocar, voltar, vivo

PREFS = f"/data/data/{PKG}/shared_prefs/sol_player_settings.xml"

def ajustar(**valores):
    """Muda a preferência como se ele tivesse escolhido no app."""
    sh("shell", "am", "force-stop", PKG)
    xml = sh("shell", "cat", PREFS)
    if "<map" not in xml:
        xml = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n"
    xml = xml.replace("<map />", "<map>\n</map>")
    for k, v in valores.items():
        xml = re.sub(rf'\s*<string name="{k}">.*?</string>', "", xml)
        xml = xml.replace("</map>", f'    <string name="{k}">{v}</string>\n</map>')
    open("/tmp/prefs.xml", "w").write(xml)
    dono = sh("shell", "stat", "-c", "%u:%g", f"/data/data/{PKG}").strip()
    sh("push", "/tmp/prefs.xml", "/data/local/tmp/prefs.xml")
    sh("shell", f"mkdir -p /data/data/{PKG}/shared_prefs; cp /data/local/tmp/prefs.xml {PREFS}; "
                f"chown -R {dono} /data/data/{PKG}/shared_prefs; restorecon -R /data/data/{PKG}/shared_prefs")

def tela(nome):
    sh("shell", "screencap", "-p", "/sdcard/t.png")
    sh("pull", "/sdcard/t.png", f"{OUT}/{nome}.png")
    return Image.open(f"{OUT}/{nome}.png").convert("RGB")

def sessao():
    """(tocando?, título) segundo o Android, não segundo o app."""
    d = sh("shell", "dumpsys", "media_session")
    i = d.find("SolPlayerSession")
    bloco = d[i:i + 3500] if i >= 0 else ""
    e = re.search(r"state=(?:PLAYING\()?(\d)", bloco.split("PlaybackState", 1)[-1])
    t = re.search(r"description=([^,\n]*)", bloco)
    return (bool(e) and e.group(1) == "3", t.group(1).strip() if t else "")

def tecla(nome, espera=2.5):
    sh("shell", "cmd", "media_session", "dispatch", nome)
    time.sleep(espera)

def capas():
    r = []
    for n in nos():
        if n.get("resource-id", "").endswith("id/itemCover"):
            a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds")))
            r.append((a, b, c, d))
    return r

def conferir_grade(nome):
    time.sleep(3)
    sh("shell", "input", "keyevent", "127")
    cs = capas()
    im = tela("grade-" + nome)
    inteiras = []
    if cs:
        maior = max(d - b for a, b, c, d in cs)
        inteiras = [q for q in cs if q[3] - q[1] >= maior - 2]
    log(f"    {nome}: {len(cs)} capas, {len(inteiras)} inteiras na tela, {sorted({(c-a, d-b) for a,b,c,d in inteiras})}")
    titulos = [n.get("text") for n in nos() if n.get("resource-id", "").endswith("id/itemTitle")]
    log(f"      títulos: {titulos}")
    if "Capa Larga" not in titulos:
        falhas.append(f"grade {nome}: a primeira música não está ligada à tela")
    if not inteiras:
        falhas.append(f"grade {nome}: nenhuma capa inteira na tela"); return
    for a, b, c, d in inteiras:
        w, h = c - a, d - b
        if abs(w - h) > 3:
            falhas.append(f"grade {nome}: capa não é quadrada ({w}x{h})")
        # Faixa: o meio de cada borda precisa ser arte, não fundo escuro.
        m = max(5, w // 40)
        for lado, caixa in (("cima", (a + w // 3, b + m, c - w // 3, b + m + 2)),
                            ("baixo", (a + w // 3, d - m - 2, c - w // 3, d - m)),
                            ("esquerda", (a + m, b + h // 3, a + m + 2, d - h // 3)),
                            ("direita", (c - m - 2, b + h // 3, c - m, d - h // 3))):
            claro = max(ImageStat.Stat(im.crop(caixa)).mean)
            if claro < 30:
                falhas.append(f"grade {nome}: faixa escura em {lado} da capa em {a},{b}")
    fora = [q for q in inteiras if q[0] < 0 or q[2] > im.width]
    if fora:
        falhas.append(f"grade {nome}: capa saindo da tela")

def conferir_anterior():
    """Três próximas e três anteriores pelo fone, com uma música tocando.
    Espera o título mudar: o emulador demora a publicar a troca."""
    def trocar(nome):
        antes = sessao()[1]
        tecla(nome, 0)
        fim = time.time() + 10
        while time.time() < fim and sessao()[1] == antes:
            time.sleep(.3)
        return sessao()[1]
    ordem = [sessao()[1]] + [trocar("next") for _ in range(3)]
    time.sleep(7)  # passados 7s, anterior ainda tem que voltar de música
    volta = [trocar("previous") for _ in range(3)]
    log(f"    ida {ordem} | volta {volta}")
    if len(set(ordem)) < 4 or volta != ordem[::-1][1:]:
        falhas.append(f"anterior pelo fone não voltou na ordem: {ordem} / {volta}")

def conferir_anterior_no_app(vezes):
    """Botões Próxima e Anterior da tela do player, já aberta."""
    def apertar(botao):
        antes = sessao()[1]
        tocar(botao, 0)
        t = time.time()
        while time.time() - t < 12 and sessao()[1] == antes:
            time.sleep(.3)
        return sessao()[1], round(time.time() - t, 1)
    for i in range(vezes):
        antes = sessao()[1]
        meio, t1 = apertar(r"^Pr[óo]xima")
        time.sleep(5)
        depois, t2 = apertar(r"^Anterior")
        log(f"    {antes} -> {meio} ({t1}s) -> {depois} ({t2}s)")
        if not antes or antes != depois or meio == antes:
            falhas.append(f"anterior no app: {antes} -> {meio} -> {depois}")

def main():
    sh("root"); time.sleep(4); sh("wait-for-device"); time.sleep(20)
    sh("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    sh("shell", "input", "keyevent", "82"); time.sleep(15)
    sh("install", "-r", "-g", sys.argv[1], timeout=300)
    sh("shell", "appops", "set", PKG, "REQUEST_INSTALL_PACKAGES", "ignore")
    sh("logcat", "-c"); sh("logcat", "-b", "crash", "-c")
    abrir()

    def grade():
        ajustar(appearance_library_layout="grade")
        abrir(); conferir_grade("em-pe")
        sh("shell", "settings", "put", "system", "accelerometer_rotation", "0")
        sh("shell", "settings", "put", "system", "user_rotation", "1"); time.sleep(4)
        conferir_grade("deitado")
        sh("shell", "settings", "put", "system", "font_scale", "1.3"); time.sleep(4)
        conferir_grade("deitado-fonte-grande")
        sh("shell", "settings", "put", "system", "user_rotation", "0"); time.sleep(4)
        conferir_grade("fonte-grande")
        sh("shell", "settings", "put", "system", "font_scale", "1.0"); time.sleep(4)
        # Girar com o menu aberto não pode deixar a engrenagem morta.
        tocar(r"Abrir o menu", 2)
        sh("shell", "settings", "put", "system", "user_rotation", "1"); time.sleep(4)
        sh("shell", "settings", "put", "system", "user_rotation", "0"); time.sleep(4)
        if achar(r"^Configurações gerais$") is None:
            tocar(r"Abrir o menu", 2.5)
            if achar(r"^Configurações gerais$") is None:
                falhas.append("engrenagem não abre depois de girar o celular")
        voltar()
    passo("Grade: em pé, deitado e fonte grande", grade)

    def sozinho():
        for volta in range(3):
            sh("shell", "am", "force-stop", PKG); abrir(); time.sleep(4)
            if sessao()[0]:
                falhas.append("abriu tocando sozinho")
        tocar(r"Capa Larga", 4)
        t, titulo = sessao()
        log(f"    tocando depois do toque: {t} ({titulo})")
        if not t:
            falhas.append("tocar na capa não tocou a música")
        sh("shell", "am", "force-stop", PKG); abrir(); time.sleep(5)
        if sessao()[0]:
            falhas.append("reabriu tocando sozinho depois de fechar no meio da música")
    passo("Nada toca sozinho ao abrir", sozinho)

    def parado():
        """Com a tela parada o app não pode ficar redesenhando (bateria)."""
        sh("shell", "am", "force-stop", PKG); abrir(); time.sleep(5)
        sh("shell", "dumpsys", "gfxinfo", PKG, "reset"); time.sleep(6)
        m = re.search(r"Total frames rendered: (\d+)", sh("shell", "dumpsys", "gfxinfo", PKG))
        n = int(m.group(1)) if m else -1
        log(f"    quadros desenhados em 6s parado: {n}")
        if n > 60:
            falhas.append(f"tela parada redesenhando sem parar ({n} quadros em 6s)")
    passo("Tela parada", parado)

    def fone():
        abrir(); tocar(r"Capa Larga", 4)
        conferir_anterior()
        def esperar(tocando, limite=6):
            """Segundos até o estado pedido valer; None se não veio."""
            t = time.time()
            while time.time() - t < limite:
                if sessao()[0] == tocando:
                    return time.time() - t
                time.sleep(.2)
            return None
        ignoradas, voltou, demoras = 0, 0, []
        for i in range(24):
            tecla("play", .1); esperar(True)
            if i % 2:
                tecla("next", .05 * (i % 12))  # pausa no meio do carregamento
            tecla("pause", 0)
            d = esperar(False)
            if d is None:
                ignoradas += 1
                log(f"    pausa {i} ignorada")
                continue
            demoras.append(d)
            time.sleep(1.5)  # pausou: tem que continuar pausado
            if sessao()[0]:
                voltou += 1
                log(f"    pausa {i} voltou a tocar sozinha")
        log(f"    24 pausas, ignoradas {ignoradas}, voltaram sozinhas {voltou}, "
            f"demora média {sum(demoras) / max(1, len(demoras)):.1f}s e maior {max(demoras or [0]):.1f}s (emulador)")
        if ignoradas or voltou:
            falhas.append(f"pausas: {ignoradas} ignoradas e {voltou} voltaram sozinhas em 24")
        tecla("play-pause", 0)
        if esperar(True) is None:
            falhas.append("botão do fone não retomou")
        sh("shell", "am", "broadcast", "-a", "android.media.AUDIO_BECOMING_NOISY", "-p", PKG)
        time.sleep(2)
        if sessao()[0]:
            falhas.append("tirar o fone não pausou")
    passo("Fone: anterior, pausa e fone tirado", fone)

    def anterior_no_app():
        W, H = tamanho()
        sh("shell", "am", "force-stop", PKG); abrir()
        tocar(r"Capa Larga", 4)
        sh("shell", "input", "keyevent", "127"); time.sleep(1)
        if achar(r"^Tocando agora") is None:
            sh("shell", "input", "tap", str(int(W * .35)), str(int(H * .93))); time.sleep(3)
        conferir_anterior_no_app(3)
        sh("shell", "input", "keyevent", "127")
    passo("Anterior no player do app", anterior_no_app)

    def botoes_de_fora():
        """Os mesmos comandos que o widget e a notificação mandam."""
        def mandar(acao, espera=3):
            sh("shell", "am", "broadcast", "-n", f"{PKG}/com.sol.player.PlayerActionReceiver",
               "-a", f"com.sol.player.ACTION_{acao}", "--include-stopped-packages")
            time.sleep(espera)
        abrir(); tocar(r"Capa Larga", 4)
        passos = [sessao()]
        for acao in ("PLAY_PAUSE", "PLAY_PAUSE", "NEXT", "PREV"):
            mandar(acao); passos.append(sessao())
        log(f"    {passos}")
        if [p[0] for p in passos] != [True, False, True, True, True] or passos[2][1] == passos[3][1] or passos[4][1] != passos[2][1]:
            falhas.append(f"comandos do widget/notificação: {passos}")
        mandar("PLAY_PAUSE")
        sh("shell", "input", "keyevent", "3"); time.sleep(2)
        sh("shell", f"kill -9 $(pidof {PKG})"); time.sleep(3)
        sh("logcat", "-c")
        mandar("PLAY_PAUSE", 1)
        tocou = False
        for _ in range(40):
            tocou = tocou or sessao()[0]
            time.sleep(.3)
        log(f"    com o app morto, tocar pelo widget: {tocou} {sessao()}")
        if not tocou:
            falhas.append("tocar pelo widget com o app fechado não funcionou")
            open(f"{OUT}/widget.log", "w").write(sh("logcat", "-d")[-60000:])
        mandar("PLAY_PAUSE")
        # Play dado logo na abertura, antes de a música ficar pronta.
        sh("shell", "am", "force-stop", PKG)
        sh("shell", "am", "start", "-W", "-n", f"{PKG}/com.sol.player.MainActivity")
        certo = False
        for _ in range(12):
            tecla("play", .4)
            if sessao()[0]:
                certo = True; break
        log(f"    play logo ao abrir: {certo}")
        if not certo:
            falhas.append("play logo ao abrir foi ignorado")
        tecla("pause", 2)
    passo("Comandos do widget e da notificação", botoes_de_fora)

    def notificacao():
        abrir(); tocar(r"Capa Larga", 4)
        sh("shell", "cmd", "statusbar", "expand-notifications"); time.sleep(3)
        tela("notificacao-tocando")
        sh("shell", "cmd", "statusbar", "collapse"); time.sleep(3)
        if achar(r"^(Internet|Do Not Disturb|Silent)$") is not None:
            voltar(3)
        tecla("pause")
        d = sh("shell", "dumpsys", "notification", "--noredact")
        canais = re.findall(r"NotificationChannel\{mId='(sol_[^']+)'.*?mImportance=(\d)", d)
        log(f"    canais: {sorted(set(canais))}")
        altos = [c for c in canais if int(c[1]) > 2]
        if altos:
            falhas.append(f"canal de aviso que interrompe: {altos}")
        if not canais:
            falhas.append("não consegui ler os canais de aviso")
    passo("Notificação de reprodução e canais silenciosos", notificacao)

    def outro_app():
        """Com outro app na frente, a busca de atualização não pode aparecer."""
        sh("shell", "am", "start", "-a", "android.settings.SETTINGS"); time.sleep(3)
        linhas = sh("shell", "dumpsys", "jobscheduler")
        ids = set(re.findall(rf"#u\d+a\d+/(\d+).*?{re.escape(PKG)}", linhas))
        for i in ids:
            sh("shell", "cmd", "jobscheduler", "run", "-f", PKG, i)
        time.sleep(12)
        frente = sh("shell", "dumpsys", "activity", "activities")
        topo = re.search(r"topResumedActivity=.*", frente)
        log(f"    tarefas: {sorted(ids)} | na frente: {topo.group(0)[:120] if topo else '?'}")
        if topo and PKG in topo.group(0):
            falhas.append("o app pulou na frente de outro app")
        tela("outro-app")
    passo("Nada aparece por cima de outro app", outro_app)

    def batida():
        W, H = tamanho()
        resumo = {}
        for estilo in ("barras", "onda", "pontos", "anel", "brilho"):
            ajustar(appearance_library_layout="grade", appearance_beat_style=estilo)
            for musica in ("Moldura", "Larga", "Tarja"):
                abrir()
                # As leituras de tela pausam a música; abre e dá play depois.
                sh("shell", "input", "keyevent", "127")
                if not tocar(rf"Capa {musica}", 3):
                    continue
                if achar(r"^Tocando agora") is None:
                    sh("shell", "input", "tap", str(int(W * .35)), str(int(H * .93))); time.sleep(3)
                time.sleep(4)  # espera a medição do arquivo
                faixa = None
                for n in nos():
                    if (n.get("resource-id", "").endswith("id/coverView") if estilo == "brilho"
                            else "Visual que reage" in n.get("content-desc", "")):
                        a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds")))
                        folga = 70 if estilo == "brilho" else 0
                        faixa = (max(0, a - folga), max(0, b - folga // 2), min(W, c + folga), d + folga)
                tecla("play", 2)
                quadros = []
                for i in range(9):
                    sh("shell", "screencap", "-p", f"/sdcard/b{i}.png")
                for i in range(9):
                    sh("pull", f"/sdcard/b{i}.png", "/tmp/b.png")
                    quadros.append(Image.open("/tmp/b.png").convert("RGB"))
                tecla("pause", 1)
                if faixa is None:
                    falhas.append(f"batida {estilo}: não achei a faixa"); continue
                recortes = [q.crop(faixa) for q in quadros]
                dif = [sum(ImageStat.Stat(ImageChops.difference(x, y)).mean) / 3
                       for x, y in zip(recortes, recortes[1:])]
                resumo[(estilo, musica)] = sum(dif) / len(dif)
                log(f"    {estilo:7} {musica:8} movimento {resumo[(estilo, musica)]:.1f} (menor {min(dif):.1f}, maior {max(dif):.1f})")
                if resumo[(estilo, musica)] < 1.0:
                    falhas.append(f"batida {estilo} quase parada em {musica}")
                lado = Image.new("RGB", (recortes[0].width // 2 * 3, recortes[0].height // 2 * 3))
                for i, q in enumerate(recortes):
                    q = q.resize((q.width // 2, q.height // 2))
                    lado.paste(q, (i % 3 * q.width, i // 3 * q.height))
                lado.save(f"{OUT}/batida-{estilo}-{musica.lower()}.png")
                quadros[4].save(f"{OUT}/tela-{estilo}-{musica.lower()}.png")
    passo("Batida em música de verdade", batida)

    def baixar():
        """Baixa um vídeo de licença aberta (Blender). O YouTube costuma
        barrar servidores: falhar aqui não prova defeito no app."""
        link = "https://www.youtube.com/watch?v=aqz-KE-bpKQ"
        abrir(); tocar(r"^Baixar", 4)
        foto("baixar")
        if tocar(r"link", 3, obrigatorio=False):
            foto("baixar-link")
            campo = next((n for n in nos() if n.get("class", "").endswith("EditText")), None)
            if campo is not None:
                x, y = centro(campo)
                sh("shell", "input", "tap", str(x), str(y))
                sh("shell", "input", "text", "'" + link + "'"); time.sleep(1)
                sh("shell", "input", "keyevent", "66"); time.sleep(20)
                foto("baixar-resultado")
                if tocar(r"^MP3|Baixar MP3", 90, obrigatorio=False):
                    foto("baixar-depois")
                    log("    arquivos: " + sh("shell", "find /sdcard/Music -name '*.mp3' -newer /data/local/tmp/prefs.xml").replace("\n", " | "))
    passo("Baixar um vídeo de licença aberta", baixar)

    log("")
    log(f"FALHAS: {len(falhas)}")
    for f in falhas:
        log(" * " + f)
    open(f"{OUT}/relatorio.txt", "w").write("\n".join(robo.linhas) + "\n")
    sys.exit(1 if any("TRAVOU" in f for f in falhas) else 0)

if __name__ == "__main__":
    main()
