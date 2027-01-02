#!/usr/bin/env python3
"""Instala a versão oficial anterior, enche de dados, instala a nova por cima
(as duas com a assinatura oficial) e confere que nada se perdeu.
Uso: atualizacao.py antigo.apk novo.apk"""
import json, re, sys, time
import xml.etree.ElementTree as ET
import robo
from robo import OUT, PKG, achar, abrir, falhas, foto, log, passo, sh, tamanho, tocar, voltar
from uso import conferir_anterior, conferir_anterior_no_app, conferir_grade, sessao

PASTA = f"/data/data/{PKG}/shared_prefs"

def ler(arquivo):
    """chave -> valor de um arquivo de preferências."""
    xml = sh("shell", "cat", f"{PASTA}/{arquivo}.xml")
    if "<map" not in xml:
        return {}
    r = {}
    for e in ET.fromstring(xml.encode()):
        r[e.get("name")] = (sorted(x.text for x in e) if e.tag == "set"
                            else e.text if e.tag == "string" else e.get("value"))
    return r

def tudo():
    nomes = sh("shell", "ls", PASTA).split()
    return {n[:-4]: ler(n[:-4]) for n in nomes if n.endswith(".xml")}

def escrever(arquivo, conteudo):
    dono = sh("shell", "stat", "-c", "%u:%g", f"/data/data/{PKG}").strip()
    open("/tmp/p.xml", "w").write(
        "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n" + conteudo + "\n</map>\n")
    sh("push", "/tmp/p.xml", "/data/local/tmp/p.xml")
    sh("shell", f"cp /data/local/tmp/p.xml {PASTA}/{arquivo}.xml; chown {dono} {PASTA}/{arquivo}.xml; "
                f"restorecon {PASTA}/{arquivo}.xml")

def versao():
    m = re.search(r"versionName=(\S+)", sh("shell", "dumpsys", "package", PKG))
    return m.group(1) if m else "nenhuma"

def main():
    antigo, novo = sys.argv[1:3]
    sh("root"); time.sleep(4); sh("wait-for-device")
    sh("shell", "settings", "put", "global", "hide_error_dialogs", "1")
    sh("shell", "input", "keyevent", "82"); time.sleep(15)
    guardado = {}

    def encher():
        log("    " + sh("install", "-g", antigo, timeout=300).strip())
        sh("shell", "appops", "set", PKG, "REQUEST_INSTALL_PACKAGES", "ignore")
        abrir(); log("    versão instalada: " + versao())
        ids = re.findall(r"_id=(\d+)", sh("shell", "content", "query", "--uri",
                         "content://media/external/audio/media", "--projection", "_id"))
        sh("shell", "am", "force-stop", PKG); time.sleep(1)
        escrever("sol_player_playlists",
                 '<set name="playlist_names"><string>Treino</string><string>Estudo</string></set>'
                 f'<string name="playlist_Treino">{",".join(ids[:3])}</string>'
                 f'<string name="playlist_Estudo">{ids[-1]}</string>')
        escrever("sol_player_favorites",
                 '<set name="favorite_ids">' + "".join(f"<string>{i}</string>" for i in ids[:2]) + "</set>")
        canais = json.dumps([{"id": f"UCteste{i:017d}", "name": f"Canal Salvo {i}", "handle": f"@salvo{i}",
                              "avatar": "", "custom_name": ""} for i in range(1, 7)])
        escrever("sol_baixador", '<string name="channels">' + canais.replace('"', "&quot;") + "</string>")
        escrever("sol_player_settings",
                 '<string name="appearance_color_mode">multicolorido</string>'
                 '<string name="background_id">vidro</string><string name="theme_id">ambar</string>'
                 '<string name="appearance_library_layout">grade</string>'
                 '<string name="appearance_beat_style">onda</string>'
                 '<int name="crossfade_seconds" value="5" /><boolean name="normalize_volume" value="true" />')
        abrir()
        # Salva um tema pelo próprio app antigo.
        tocar(r"Abrir o menu", 2); tocar(r"^Temas", 3)
        if tocar(r"Salvar meu tema|Novo tema", 2):
            sh("shell", "input", "text", "MeuTema"); time.sleep(1)
            tocar(r"^Salvar$", 2)
        foto("antes-temas")
        sh("shell", "am", "force-stop", PKG); abrir()
        foto("antes-musicas")
        tocar(r"^Playlists", 3); foto("antes-playlists")
        sh("shell", "am", "force-stop", PKG); time.sleep(2)
        guardado.update(tudo())
        log(f"    guardado: { {k: len(v) for k, v in guardado.items()} }")
        if "MeuTema" not in str(guardado):
            falhas.append("não consegui salvar um tema na versão antiga para o teste")
    passo("Versão antiga cheia de dados", encher)

    def atualizar():
        r = sh("install", "-r", novo, timeout=300).strip()
        log("    " + r + " | agora: " + versao())
        if "Success" not in r:
            falhas.append("a versão nova não instalou por cima: " + r); return
        if tudo() != guardado:
            falhas.append("os dados mudaram só de instalar")
        abrir(); time.sleep(4)
        if sessao()[0]:
            falhas.append("depois de atualizar abriu tocando sozinho")
        conferir_grade("depois-de-atualizar")
        foto("depois-musicas")
        if achar(r"^Multi Music$") is None or achar(r"^Multiplayer$") is not None:
            falhas.append("o nome Multi Music não aparece no topo")
        tocar(r"^Playlists", 3); foto("depois-playlists")
        for nome in ("Treino", "Estudo"):
            if achar(nome) is None:
                falhas.append(f"playlist {nome} sumiu da tela")
        tocar(r"^Baixar", 5); foto("depois-canais")
        if achar(r"Canal Salvo") is None:
            falhas.append("os canais salvos não aparecem")
        voltar(3); abrir()
        tocar(r"Abrir o menu", 2); tocar("Personaliza", 3); tocar(r"^Temas do aplicativo", 3)
        foto("depois-temas")
        if achar("MeuTema") is None:
            falhas.append("o tema salvo não aparece")
        sh("shell", "am", "force-stop", PKG); time.sleep(2)
        agora = tudo()
        for arq, pares in guardado.items():
            # Estado que muda sozinho ao usar: posição tocada e verificações.
            if arq in ("sol_update", "sol_player_playback_state"):
                continue
            for k, v in pares.items():
                if agora.get(arq, {}).get(k) != v:
                    marca = re.search(r"(_ms|_at|last|check|log|version|migr)", k)
                    log(f"    {'mudou' if marca else 'PERDEU'} {arq}/{k}: {str(v)[:80]} -> {str(agora.get(arq, {}).get(k))[:80]}")
                    if not marca:
                        falhas.append(f"mudou depois de atualizar: {arq}/{k}")
    passo("Instalar por cima e conferir", atualizar)

    def tocar_depois():
        abrir(); tocar(r"Capa Larga", 4)
        if not sessao()[0]:
            falhas.append("depois de atualizar não tocou"); return
        conferir_anterior()
        W, H = tamanho()
        if achar(r"^Tocando agora") is None:
            sh("shell", "input", "tap", str(int(W * .35)), str(int(H * .93))); time.sleep(3)
        conferir_anterior_no_app(6)
        sh("shell", "cmd", "media_session", "dispatch", "pause"); time.sleep(4)
        if sessao()[0]:
            falhas.append("depois de atualizar a pausa foi ignorada")
    passo("Tocar, anterior e pausa na versão nova", tocar_depois)

    log("")
    log(f"FALHAS: {len(falhas)}")
    for f in falhas:
        log(" * " + f)
    open(f"{OUT}/relatorio.txt", "w").write("\n".join(robo.linhas) + "\n")

main()
