# Version: v27.3
import os
import sys
import re
import subprocess
import requests
from bs4 import BeautifulSoup
from PIL import Image, ImageChops
import pytesseract
from yt_dlp import YoutubeDL
from datetime import datetime

def fetch_bilibili_info():
    headers = {
        'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36',
        'Referer': 'https://www.bilibili.com/'
    }
    
    url = None
    for arg in sys.argv[1:]:
        if 'http' in arg:
            match = re.search(r'https?://[^\s]+', arg)
            if match:
                url = match.group(0)
                break
                
    if not url:
        print("\n\n錯誤：找不到 B 站的 http 網址\n\n")
        return None, None, None

    # 從網址精確提取影片 ID (包含短網址後綴或標準 BV/av 號)
    video_id = "bilibili"
    id_match = re.search(r'([a-zA-Z0-9]+)/?(?:\?|$|)', url)
    if id_match:
        video_id = id_match.group(1)
    elif 'video/' in url:
        id_match_long = re.search(r'video/([a-zA-Z0-9]+)', url)
        if id_match_long:
            video_id = id_match_long.group(1)

    try:
        res = requests.get(url, headers=headers, timeout=10)
    except Exception as e:
        print(f"\n\n錯誤：網路連線失敗 - {str(e)}\n\n")
        return None, None, url

    if res.status_code != 200:
        print(f"\n\n錯誤：無法存取網頁 (Status code: {res.status_code})\n\n")
        return None, None, url

    soup = BeautifulSoup(res.text, 'html.parser')

    title = None
    title_meta = soup.find('meta', property='og:title')
    if title_meta:
        title = title_meta.get('content')
    if not title and soup.title:
        title = soup.title.string

    if not title:
        print("\n\n錯誤：找不到影片標題\n\n")
        return None, None, url

    title = re.sub(r'_(哔哩哔哩_bilibili|Stream|视频)$', '', title).strip()

    img_meta = soup.find('meta', property='og:image')
    if not img_meta or not img_meta.get('content'):
        print("\n\n錯誤：找不到封面圖片連結\n\n")
        return title, "無法識別 [找不到封面連結]", url

    img_url = img_meta['content']
    if img_url.startswith('//'):
        img_url = 'https:' + img_url

    cover_filename = f"cover_{video_id}.jpg"

    try:
        img_res = requests.get(img_url, headers=headers, timeout=10)
    except Exception as e:
        print(f"\n\n錯誤：封面圖片請求失敗 - {str(e)}\n\n")
        return title, "無法識別 [封面下載失敗]", url

    if img_res.status_code != 200:
        print(f"\n\n錯誤：無法下載封面圖片 (Status code: {img_res.status_code})\n\n")
        return title, "無法識別 [封面下載錯誤]", url

    with open(cover_filename, 'wb') as f:
        f.write(img_res.content)

    if os.path.exists(cover_filename) and os.path.getsize(cover_filename) == 0:
        print("\n\n錯誤：下載的封面圖片大小為 0 位元組\n\n")
        return title, "無法識別 [封面大小為0]", url

    # 圖片自動裁切與優化處理
    ocr_text = "無法識別 [字串為空]"
    try:
        img = Image.open(cover_filename)
        if img.mode != 'RGB':
            img = img.convert('RGB')

        # 自動偵測並裁切四周的大片純黑邊框
        bg = Image.new(img.mode, img.size, (0, 0, 0))
        diff = ImageChops.difference(img, bg)
        diff = ImageChops.add(diff, diff, 2.0, -100)
        bbox = diff.getbbox()

        if bbox:
            img = img.crop(bbox)
            # 將裁切後的核心文字區域放大兩倍，大幅提升辨識率
            img = img.resize((img.width * 4, img.height * 4), Image.Resampling.LANCZOS)

        ocr_result = pytesseract.image_to_string(img, lang='chi_sim').strip()
        if ocr_result:
            ocr_text = ocr_result
    except Exception as e:
        ocr_text = f"錯誤：OCR 執行失敗 - {str(e)}"

    print("\n")
    print(f"標題：{title}")
    print(f"封面文字：{ocr_text}")
    print(f"打開指令：termux-open {cover_filename}")
    print(f"原網址：{url}")
    print("\n")

    return title, ocr_text, url

def extract_clean_url(input_string):
    # 使用正規表示式精確擷取 http 或 https 開頭的完整網址，自動忽略前後的中文與雜質
    url_match = re.search(r'https?://[^\s]+', input_string)
    if url_match:
        return url_match.group(0)
    return None

def process_bilibili(raw_input, f3_title, f3_ocr, f3_url):
    print("正在剖析影片資訊...")
    url = extract_clean_url(raw_input)
    if not url:
        url = raw_input.strip()

    ydl_get_id_opts = {'quiet': True}
    with YoutubeDL(ydl_get_id_opts) as ydl:
        try:
            info = ydl.extract_info(url, download=False)
            video_id = info.get('id')
            if not video_id:
                raise ValueError("無法從解析結果中取得影片 ID")
        except Exception as e:
            print(f"解析網址失敗：{e}")
            time_tag = datetime.now().strftime('%Y%m%d%H%M')
            print(f"[{time_tag}][Version: v27.3] 執行結束。")
            return

    audio_file = f"{video_id}.wav"
    output_txt = f"{video_id}.txt"

    if os.path.exists(audio_file):
        print(f"發現已下載檔案 {audio_file}，跳過下載流程。")
    else:
        print(f"開始下載音訊並儲存為 {audio_file}...")
        ydl_opts = {
            'format': 'bestaudio/best',
            'outtmpl': f"{video_id}.%(ext)s",
            'postprocessors': [{
                'key': 'FFmpegExtractAudio',
                'preferredcodec': 'wav',
            }],
            'postprocessor_args': [
                '-ar', '16000',
                '-ac', '1',
            ],
            'quiet': False,
        }
        with YoutubeDL(ydl_opts) as ydl:
            try:
                ydl.download([url])
            except Exception as e:
                print(f"下載程序發生錯誤：{e}")
                time_tag = datetime.now().strftime('%Y%m%d%H%M')
                print(f"[{time_tag}][Version: v27.3] 執行結束。")
                return

    if not os.path.exists(audio_file):
        print("下載失敗，找不到轉換後的 wav 檔案。")
        time_tag = datetime.now().strftime('%Y%m%d%H%M')
        print(f"[{time_tag}][Version: v27.3] 執行結束。")
        return

    print("開始進行語音文字轉化，此過程可能需要幾分鐘，請耐心等候...")
    print("正在調用 whisper.cpp 進行本地高速轉錄（已抑制洗屏輸出）...")

    whisper_path = os.path.expanduser("~/whisper.cpp/build/bin/whisper-cli")
    model_path = os.path.expanduser("~/whisper.cpp/models/ggml-base.bin")

    cmd = [
        whisper_path,
        "-m", model_path,
        "-f", audio_file,
        "-l", "zh",
        "--output-txt"
    ]

    try:
        # 位置一：在解碼執行前，加上動態時間標籤
        time_tag = datetime.now().strftime('%Y%m%d%H%M')
        print(f"\n[{time_tag}][提示] 本地神經網路解碼中，因已封鎖洗屏文字，畫面將暫停跳動，請勿關閉視窗...")
        
        subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL)
        
        default_output = f"{audio_file}.txt"
        
        if os.path.exists(default_output):
            with open(default_output, 'r', encoding='utf-8') as f:
                whisper_content = f.read()
            
            os.remove(default_output)
            if os.path.exists(output_txt):
                os.remove(output_txt)
                
            with open(output_txt, 'w', encoding='utf-8') as f:
                if f3_title:
                    f.write(f"標題：{f3_title}\n")
                    f.write(f"封面文字：{f3_ocr}\n")
                    f.write(f"原網址：{f3_url}\n\n")
                f.write(whisper_content)
                
            print(f"\n轉錄完成！結果已精確儲存至：{output_txt}")
            
            if os.path.exists(audio_file):
                os.remove(audio_file)
        else:
            print("\n轉錄已結束，但未偵測到預期輸出的文字檔。")

    except subprocess.CalledProcessError as e:
        print(f"轉錄程序出錯：{e}")
        
    # 位置二：在程式結束行最前面，加上動態時間標籤
    time_tag = datetime.now().strftime('%Y%m%d%H%M')
    print(f"[{time_tag}][Version: v27.3] 執行結束。")

if __name__ == "__main__":
    print("[Version: v27.3] 腳本啟動...")
    if len(sys.argv) < 2:
        print("[Version: v27.3] 使用方法: python b5.py <B站影片網址或包含中文的網址字串>")
    else:
        # 1. 執行完整的 F3 邏輯並取得變數
        f3_title, f3_ocr, f3_url = fetch_bilibili_info()
        
        # 2. 如果成功拿到 F3 提取的 URL，則將該 URL 傳入 B3 下載轉錄流程
        if f3_url:
            process_bilibili(f3_url, f3_title, f3_ocr, f3_url)
        else:
            # 防錯回退備用機制
            process_bilibili(sys.argv[1], f3_title, f3_ocr, f3_url)

