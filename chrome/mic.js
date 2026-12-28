document.getElementById('ask').addEventListener('click', async () => {
  const note = document.getElementById('note');
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    stream.getTracks().forEach((t) => t.stop());
    note.textContent = '許可できました。このページを閉じ、動画のページで「おとじまく」をもう一度押してください。';
  } catch (e) {
    note.textContent = e.name === 'NotFoundError' ? 'マイクが見つかりません。接続を確認してください。'
      : '許可されませんでした。アドレスバー左のマークからマイクを許可してください。Macでは「システム設定 → プライバシーとセキュリティ → マイク」でGoogle Chromeもオンにします。';
  }
});
