#!/usr/bin/env python3
"""Robô de teste: usa o app no emulador, fotografa cada tela e acusa travamentos.
Saída em resultado/ (relatorio.txt, fotos e quadros das animações)."""
import os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG = "com.multiplayer.app"
OUT = "resultado"
os.makedirs(OUT, exist_ok=True)
linhas, falhas = [], []
contador = [0]

def sh(*args, check=False, timeout=90):
    try:
        p = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
        return p.stdout.decode("utf-8", "replace")
    except subprocess.TimeoutExpired:
        return ""

def log(msg):
    print(msg, flush=True)
    linhas.append(msg)

def nos():
    for _ in range(5):
        sh("shell", "rm", "-f", "/sdcard/ui.xml")
        aviso = sh("shell", "uiautomator dump /sdcard/ui.xml 2>&1")
        xml = sh("shell", "cat", "/sdcard/ui.xml")
        if xml.startswith("<?xml"):
            try:
                r = list(ET.fromstring(xml.encode()).iter("node"))
                # Aviso de travamento do sistema do emulador (não do app).
                travado = [n for n in r if re.search(r"isn.t responding", n.get("text", ""))]
                if travado and "Multiplayer" not in travado[0].get("text"):
                    for n in r:
                        if n.get("text") == "Wait":
                            x, y = centro(n)
                            sh("shell", "input", "tap", str(x), str(y)); time.sleep(3)
                    continue
                return r
            except ET.ParseError:
                pass
        # Com música tocando o visualizador nunca para de se mexer
        # e o Android não consegue ler a tela: pausa e tenta de novo.
        sh("shell", "input", "keyevent", "127")
        time.sleep(1)
    contador[0] += 1
    log(f"  (não consegui ler a tela: {aviso.strip()[:120]})")
    sh("shell", "screencap", "-p", "/sdcard/t.png")
    sh("pull", "/sdcard/t.png", f"{OUT}/{contador[0]:02d}-sem-leitura.png")
    return []

def centro(n):
    a, b, c, d = map(int, re.findall(r"\d+", n.get("bounds")))
    return (a + c) // 2, (b + d) // 2

def achar(padrao):
    r = re.compile(padrao, re.I)
    for n in nos():
        if r.search(n.get("text", "")) or r.search(n.get("content-desc", "")):
            return n
    return None

def tocar(padrao, espera=2.5, obrigatorio=True):
    n = achar(padrao)
    if n is None:
        if obrigatorio:
            falhas.append(f"não encontrei na tela: {padrao}")
            log(f"  FALHA: não encontrei '{padrao}'")
        return False
    x, y = centro(n)
    log(f"    toque em {padrao!r}: {x},{y}")
    sh("shell", "input", "tap", str(x), str(y))
    time.sleep(espera)
    return True

def foto(nome):
    contador[0] += 1
    arq = f"{contador[0]:02d}-{nome}"
    sh("shell", "screencap", "-p", "/sdcard/t.png")
    sh("pull", "/sdcard/t.png", f"{OUT}/{arq}.png")
    textos = [n.get("text") or n.get("content-desc") for n in nos()]
    with open(f"{OUT}/{arq}.txt", "w") as f:
        f.write("\n".join(t for t in textos if t))

def vivo(passo):
    if sh("get-state").strip() != "device":
        falhas.append(f"EMULADOR CAIU em: {passo}")
        log(f"  FALHA: o emulador desligou em '{passo}'")
        open(f"{OUT}/relatorio.txt", "w").write("\n".join(linhas) + "\n")
        sys.exit(2)
    buf = sh("logcat", "-d", "-b", "crash")
    if f"Process: {PKG}" in buf:
        falhas.append(f"TRAVOU em: {passo}")
        log(f"  FALHA: o app travou em '{passo}'")
        with open(f"{OUT}/travamento-{contador[0]}.log", "w") as f:
            f.write(buf[-20000:])
        sh("logcat", "-b", "crash", "-c")
        abrir()
        return False
    return True

def abrir():
    sh("shell", "am", "start", "-n", f"{PKG}/com.sol.player.MainActivity")
    time.sleep(5)
    # Se o player ficou por cima, fecha para voltar à biblioteca.
    if achar(r"^Tocando agora$") is not None:
        voltar(3)

def voltar(espera=1.5):
    sh("shell", "input", "keyevent", "4")
    time.sleep(espera)

def passo(nome, fn):
    log(f"- {nome}")
    try:
        fn()
    except Exception as e:
        falhas.append(f"{nome}: erro no robô ({e})")
        log(f"  erro no robô: {e}")
    vivo(nome)

def gravar(nome, acao, segundos=3):
    """Deixa as animações 10x mais lentas e fotografa quadro a quadro
    (gravar vídeo derruba o emulador)."""
    sh("shell", "settings", "put", "global", "animator_duration_scale", "10")
    time.sleep(0.5)
    acao()
    for i in range(8):
        sh("shell", "screencap", "-p", f"/sdcard/q{i}.png")
    for i in range(8):
        sh("pull", f"/sdcard/q{i}.png", f"{OUT}/{nome}-q{i}.png")
    sh("shell", "settings", "put", "global", "animator_duration_scale", "1")
    time.sleep(2)

def tamanho():
    m = re.findall(r"(\d+)x(\d+)", sh("shell", "wm", "size"))
    return tuple(map(int, m[-1]))

def main():
    # o emulador é lento: esconde avisos de "não está respondendo" de outros apps
    sh("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    sh("shell", "am", "broadcast", "-a", "android.intent.action.CLOSE_SYSTEM_DIALOGS")
    sh("shell", "input", "keyevent", "82")
    time.sleep(20)
    sh("install", "-r", "-g", sys.argv[1], timeout=300)
    sh("shell", "appops", "set", PKG, "REQUEST_INSTALL_PACKAGES", "ignore")
    sh("logcat", "-c"); sh("logcat", "-b", "crash", "-c")
    abrir()
    W, H = tamanho()

    def inicio():
        foto("musicas")
        if achar(r"Robo Um") is None:
            falhas.append("as músicas de teste não aparecem na lista")
    passo("Abrir o app (tela Músicas)", inicio)

    def tocar_musica():
        gravar("anim-abrir-player", lambda: tocar(r"^Robo Um", 0.5), 4)
        time.sleep(1)
        if achar(r"Aleat[óo]rio") is None:
            tocar(r"Robo (Um|Dois|Tr)", 2, obrigatorio=False)
        foto("player")
    passo("Tocar uma música e abrir o player", tocar_musica)

    def trocar():
        pontos = {}
        for nome, alvo in (("proxima", r"^Pr[óo]xim"), ("anterior", r"^Anterior")):
            n = achar(alvo)
            if n is None:
                falhas.append(f"não encontrei na tela: {alvo}")
                continue
            pontos[nome] = centro(n)
        for nome, (x, y) in pontos.items():
            gravar("anim-" + nome, lambda: sh("shell", "input", "tap", str(x), str(y)))
            foto("player-" + nome)
    passo("Próxima e anterior", trocar)

    def gestos():
        gravar("anim-gesto", lambda: sh("shell", "input", "swipe",
               str(int(W * .7)), str(int(H * .3)), str(int(W * .25)), str(int(H * .35)), "150"), 3)
        foto("player-depois-do-gesto")
    passo("Trocar de música arrastando a capa", gestos)

    def arrastar_para_fechar():
        tocar(r"^Tocando agora", 0.5, obrigatorio=False)
        gravar("anim-arrastar-fechar", lambda: sh("shell", "input", "swipe",
               str(W // 2), str(int(H * .06)), str(W // 2), str(int(H * .6)), "250"), 3)
        time.sleep(2)
        foto("fechado-arrastando")
        if achar(r"Abrir o menu") is None:
            falhas.append("arrastar o topo para baixo não fechou o player")
        sh("shell", "input", "tap", str(int(W * .35)), str(int(H * .93)))
        time.sleep(3)
    passo("Fechar o player arrastando para baixo", arrastar_para_fechar)

    def controles():
        for alvo in (r"Aleat[óo]rio", r"Repetir|Repeti", r"^(Favorit)", r"Pausar|Tocar"):
            tocar(alvo, 1, obrigatorio=False)
        foto("player-controles")
    passo("Aleatório, repetir, favoritar, pausar", controles)

    for nome, alvo in (("fila", r"Fila de reprodu"), ("letra", r"Letra$"), ("ficha", r"Ficha"),
                       ("ajustes", r"Configura[çc][õo]es de reprodu")):
        def folha(alvo=alvo, nome=nome):
            if tocar(alvo, 2.5):
                foto("player-" + nome)
                if nome == "ajustes":
                    sh("shell", "input", "swipe", str(W // 2), str(int(H * .8)), str(W // 2), str(int(H * .25)), "300")
                    time.sleep(1.5)
                    foto("player-ajustes-fim")
                voltar()
        passo(f"Player: {nome}", folha)

    def visuais():
        def animacoes(v):
            # Prévias se mexendo impedem o Android de ler a tela.
            sh("shell", "settings", "put", "global", "animator_duration_scale", v)
            time.sleep(0.8)
        def rolar(de, ate):
            sh("shell", "input", "swipe", str(W // 2), str(int(H * de)),
               str(W // 2), str(int(H * ate)), "900")
            time.sleep(1.5)
        animacoes("0")
        # Uma folha só: escolhe os cinco em sequência e confere a marca.
        if not tocar(r"Configura[çc][õo]es de reprodu", 2.5):
            return
        for estilo in ("Barras", "Onda", "Pontos", "Anel", "Brilho"):
            for _ in range(6):
                n = achar(rf"^Estilo {estilo}")
                if n is not None and centro(n)[1] < H * .88:
                    break
                rolar(.8, .55)
            if n is None:
                falhas.append(f"não encontrei o estilo {estilo}")
                continue
            x, y = centro(n)
            sh("shell", "input", "tap", str(x), str(y))
            time.sleep(1.5)
            if achar(rf"^Estilo {estilo}.*selecionado") is None:
                falhas.append(f"tocar em {estilo} não escolheu o estilo")
        foto("estilos")
        voltar()
        foto("player-com-brilho")
        if tocar(r"Configura[çc][õo]es de reprodu", 2.5) and tocar(r"^Equalizador", 2.5):
            foto("equalizador")
            if (rolar(.85, .35) or tocar(r"^Perfil Rock", 1.5)):
                if achar(r"^Perfil Rock, selecionado") is None:
                    falhas.append("tocar no perfil Rock não escolheu o perfil")
                foto("equalizador-rock")
            voltar()
        animacoes("1")
    passo("Cinco visuais e equalizador", visuais)

    def fechar():
        gravar("anim-fechar-player", lambda: voltar(0.2), 3)
        foto("depois-de-fechar-player")
    passo("Fechar o player", fechar)

    def mini():
        gravar("anim-mini-para-player", lambda: sh("shell", "input", "tap", str(int(W * .35)), str(int(H * .93))), 4)
        foto("player-pelo-mini")
        voltar()
    passo("Abrir o player pelo mini player", mini)

    for aba in ("Playlists", "Artistas", "Músicas", "Baixar"):
        def ir(aba=aba):
            tocar(rf"^{aba}", 3)
            foto("aba-" + aba.lower().replace("ú", "u"))
        passo(f"Aba {aba}", ir)
    passo("Voltar da aba Baixar", lambda: (voltar(), abrir()))

    def deslizar_abas():
        abrir()
        tocar(r"^Playlists", 2.5)
        sh("shell", "input", "swipe", str(int(W * .85)), str(int(H * .55)), str(int(W * .1)), str(int(H * .55)), "500")
        time.sleep(2.5)
        foto("deslizou-para-artistas")
        if achar(r"Nova playlist") is not None or achar(r"Canal Teste 1") is None:
            falhas.append("deslizar para o lado não foi de Playlists para Artistas")
        sh("shell", "input", "swipe", str(int(W * .1)), str(int(H * .55)), str(int(W * .85)), str(int(H * .55)), "500")
        time.sleep(2.5)
        foto("deslizou-de-volta")
    passo("Trocar de aba deslizando", deslizar_abas)

    def toque():
        abrir()
        sh("shell", "input", "tap", str(int(W * .35)), str(int(H * .93)))
        time.sleep(3)
        antes = sh("shell", "settings", "get", "system", "ringtone").strip()
        sh("shell", "appops", "set", PKG, "WRITE_SETTINGS", "allow")
        if tocar(r"Ficha", 2.5):
            for _ in range(4):
                if achar(r"Definir como toque"):
                    break
                sh("shell", "input", "swipe", str(W // 2), str(int(H * .8)), str(W // 2), str(int(H * .4)), "300")
                time.sleep(1.5)
            foto("ficha-toque")
            if tocar(r"Definir como toque", 3):
                depois = sh("shell", "settings", "get", "system", "ringtone").strip()
                log(f"    toque do celular: {antes} -> {depois}")
                if depois == antes:
                    falhas.append("definir como toque não mudou o toque do celular")
        voltar()
    passo("Definir como toque", toque)

    def busca():
        if tocar(r"Buscar|Pesquisar|Busca", 2, obrigatorio=False):
            sh("shell", "input", "text", "Dois"); time.sleep(2)
            foto("busca")
            voltar(); voltar()
        abrir()
    passo("Busca pela lupa", busca)

    for item in ("Personaliza", "Configurações avan", "Notifica", "Armazenamento", "Sobre"):
        def menu(item=item):
            nome = item.split()[0].lower().replace("ç", "c").replace("õ", "o")
            abrir()
            if not tocar(r"Abrir o menu", 2):
                return
            foto("menu-" + nome)
            if achar(r"^(Temas|Biblioteca|Baixar|Playlists.*)$") is not None:
                falhas.append("o menu ainda tem botão repetido")
            if tocar(item, 4):
                foto("tela-" + nome)
                if nome == "armazenamento":
                    sh("shell", "input", "swipe", str(W // 2), str(int(H * .85)),
                       str(W // 2), str(int(H * .2)), "400")
                    time.sleep(2); foto("tela-armazenamento-fim")
                voltar(2.5)
                if achar(r"^Configurações gerais$") is None:
                    falhas.append(f"voltar de {item} não caiu nas Configurações gerais")
                voltar()
        passo(f"Menu: {item}", menu)

    def tema_e_volta():
        abrir()
        tocar(r"Abrir o menu", 2); tocar("Personaliza", 3)
        sh("shell", "input", "swipe", str(W // 2), str(int(H * .8)), str(W // 2), str(int(H * .5)), "900")
        time.sleep(1.5)
        ns = [n for n in nos() if n.get("text") == "Cor do aplicativo"]
        if ns:
            x, y = centro(ns[-1])
            sh("shell", "input", "tap", str(x), str(y)); time.sleep(2)
        foto("escolher-cor")
        if tocar(r"^(Vinho|Âmbar)$", 3):
            voltar(4)
            foto("menu-depois-de-mudar-cor")
            if achar(r"^Configurações gerais$") is None:
                falhas.append("mudar a cor e voltar não caiu nas Configurações gerais")
    passo("Mudar a cor e voltar", tema_e_volta)

    def girar():
        abrir()
        sh("shell", "settings", "put", "system", "accelerometer_rotation", "0")
        sh("shell", "settings", "put", "system", "user_rotation", "1"); time.sleep(4)
        foto("deitado")
        sh("shell", "settings", "put", "system", "user_rotation", "0"); time.sleep(3)
    passo("Girar o celular", girar)

    def fonte():
        sh("shell", "settings", "put", "system", "font_scale", "1.3")
        sh("shell", "am", "force-stop", PKG); abrir()
        foto("fonte-grande")
        sh("shell", "settings", "put", "system", "font_scale", "1.0")
    passo("Fonte grande (1,3x)", fonte)

    log("")
    log(f"FALHAS: {len(falhas)}")
    for f in falhas:
        log(" * " + f)
    open(f"{OUT}/relatorio.txt", "w").write("\n".join(linhas) + "\n")
    travou = any(f.startswith("TRAVOU") for f in falhas)
    sys.exit(1 if travou else 0)

if __name__ == "__main__":
    main()
