async function load() {
  const me = await (await fetch('/api/me')).json();
  const authBox = document.getElementById('authBox');
  const dashboard = document.getElementById('dashboard');

  if (!me.authorized) {
    authBox.innerHTML = `
      <h3>Авторизация</h3>
      <p>osu: ${me.hasOsu ? '✅' : '❌'} | Discord: ${me.hasDiscord ? '✅' : '❌'}</p>
      <a class="btn" href="/auth/osu">Войти через osu!</a>
      <a class="btn" href="/auth/discord">Войти через Discord</a>
    `;
    return;
  }

  authBox.remove();
  dashboard.classList.remove('hidden');
  document.getElementById('avatar').src = me.user.avatar;
  document.getElementById('username').innerText = me.user.username;
  document.getElementById('summary').innerText = `PP: ${Math.round(me.user.pp)} · Rank #${me.user.globalRank} · Плеев: ${me.user.playCount} · Часов: ${me.user.playTimeHours}`;
  const source = document.getElementById('avatarSource');
  source.value = me.user.avatarSource;
  source.onchange = async () => {
    await fetch('/api/avatar-source', { method: 'POST', headers: {'Content-Type':'application/json'}, body: JSON.stringify({ source: source.value })});
    location.reload();
  };

  const labels = ['PP', 'Часы игры', 'Плеи'];
  const data = [Math.round(me.user.pp), me.user.playTimeHours, me.user.playCount];
  new Chart(document.getElementById('statsChart'), {
    type: 'bar',
    data: { labels, datasets: [{ label: 'Статистика osu!', data }] }
  });

  const ppLabels = me.topPlays.map((_, i) => `#${i+1}`);
  const ppData = me.topPlays.map(x => Math.round(x.pp));
  new Chart(document.getElementById('topPpChart'), {
    type: 'line',
    data: { labels: ppLabels, datasets: [{ label: 'PP топ-игр', data: ppData }] }
  });

  document.getElementById('topPlays').innerHTML = me.topPlays.map(x =>
    `<li>${x.beatmap} [${x.difficulty}] — ${Math.round(x.pp)}pp · ${(x.acc*100).toFixed(2)}% · combo ${x.combo}</li>`
  ).join('');
}
load();
