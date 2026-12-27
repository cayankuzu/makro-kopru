// Denenebilir köprü: YT Music kartındaki işlem, telefonda ölçülen süre kadar sonra makro kartına yansır.
(() => {
  const kok = document.getElementById("deneme"), sen = kok.querySelector(".sen"), makro = kok.querySelector(".makro");
  const akis = kok.querySelector(".akis"), sureYazi = kok.querySelector("[data-sure]"), hal = kok.querySelector("[data-hal]"), cal = kok.querySelector('[data-is="cal"]');
  const sarkilar = [["Gece Vapuru", "Yakamoz Kulübü", 42], ["Son Tramvay", "Cam Kenarı", 36], ["Pazartesiye Kalan", "Mavi Kiremit", 48]];
  const a = { kart: sen, no: 0, t: 14, calar: true }, b = { kart: makro, no: 0, t: 14, calar: true };
  let bekleyen;

  const yaz = (o) => {
    const [ad, kim] = sarkilar[o.no];
    o.kart.querySelector("[data-ad]").textContent = ad; o.kart.querySelector("[data-kim]").textContent = kim;
    o.kart.querySelector("[data-kapak]").src = `assets/kapak-${o.no + 1}.webp`;
  };
  const cizgi = (o) => { o.kart.querySelector("[data-cizgi]").style.transform = `scaleX(${o.t / sarkilar[o.no][2]})`; };
  const yansit = (sn, ne) => {
    clearTimeout(bekleyen); sureYazi.textContent = `${sn.toLocaleString("tr")} sn`;
    akis.classList.remove("git"); akis.getBoundingClientRect(); akis.style.setProperty("--sure", `${sn}s`); akis.classList.add("git");
    makro.classList.add("bekle"); hal.textContent = ne;
    bekleyen = setTimeout(() => {
      b.no = a.no; b.calar = a.calar; b.t = a.t; yaz(b); cizgi(b); makro.classList.remove("bekle");
      hal.textContent = b.calar ? "Çalıyor, eşleşme aranıyor" : "Durdu";
    }, sn * 1000);
  };
  const isler = {
    sonra() { a.no = (a.no + 1) % sarkilar.length; a.t = 0; a.calar = true; yaz(a); yansit(1.4, "Aynı şarkı açılıyor"); },
    bas() { a.t = 0; a.calar = true; yansit(1.6, "Baştan başlatılıyor"); },
    cal() { a.calar = !a.calar; a.calar ? yansit(2.4, "Devam ettiriliyor") : yansit(1, "Durduruluyor"); },
  };
  kok.addEventListener("click", (e) => {
    const d = e.target.closest("[data-is]"); if (!d) return; isler[d.dataset.is](); cizgi(a);
    cal.setAttribute("aria-label", a.calar ? "Durdur" : "Çal");
    cal.querySelector("[data-simge]").setAttribute("d", a.calar ? "M7 5h3.6v14H7zM13.4 5H17v14h-3.6z" : "M8 5l11 7-11 7z");
  });
  setInterval(() => {
    for (const o of [a, b]) if (o.calar && !(o === b && makro.classList.contains("bekle"))) { o.t += 0.25; cizgi(o); }
    if (a.t >= sarkilar[a.no][2]) isler.sonra();
  }, 250);
  yaz(a); yaz(b); cizgi(a); cizgi(b);
})();

// Sürüm numarası ve geçmişi GitHub'daki yayınlardan; ulaşılamazsa sayfadaki yazılı hâli kalır.
(async () => {
  try {
    const y = await fetch("https://api.github.com/repos/cayankuzu/makro-kopru/releases?per_page=5"); if (!y.ok) return;
    const liste = (await y.json()).filter((r) => !r.draft && !r.prerelease); if (!liste.length) return;
    document.getElementById("surum").textContent = `Sürüm ${liste[0].tag_name.slice(1)}`;
    document.getElementById("gecmis").replaceChildren(...liste.map((r) => {
      const li = document.createElement("li"), ust = document.createElement("p"), ad = document.createElement("b"), t = document.createElement("time"), not = document.createElement("p");
      ad.textContent = r.tag_name.slice(1); t.dateTime = r.published_at.slice(0, 10);
      t.textContent = new Date(r.published_at).toLocaleDateString("tr-TR", { day: "numeric", month: "long", year: "numeric" });
      not.textContent = r.body; ust.append(ad, " ", t); li.append(ust, not); return li;
    }));
  } catch { /* çevrimdışı */ }
})();
