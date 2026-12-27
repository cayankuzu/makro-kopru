@echo off
chcp 65001 >nul
title Makro Köprü
set "ADB=%~dp0platform-tools\adb.exe"
if not exist "%ADB%" set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
if not exist "%ADB%" for %%i in (adb.exe) do set "ADB=%%~$PATH:i"
if not defined ADB goto adbyok
echo Telefon aranıyor...
set BULUNDU=
set IZIN=
for /f "skip=1 tokens=1,2" %%a in ('"%ADB%" devices') do (
  if "%%b"=="device" call :baslat %%a
  if "%%b"=="unauthorized" set IZIN=1
)
if defined BULUNDU goto son
if defined IZIN echo Telefonda çıkan "USB hata ayıklamasına izin ver" penceresini onayla, sonra bu dosyayı yeniden aç.
if not defined IZIN echo Telefon bulunamadı. Kabloyu tak, telefonda Geliştirici seçenekleri içinden USB hata ayıklamayı aç, sonra yeniden dene.
pause
exit /b 1
:adbyok
echo Google'ın "platform-tools" paketi gerekiyor. İndirme sayfası açılıyor.
echo İndirdiğin zip dosyasındaki platform-tools klasörünü bu dosyanın yanına çıkar, sonra yeniden aç.
start "" https://developer.android.com/tools/releases/platform-tools
pause
exit /b 1
:son
%SystemRoot%\System32\timeout.exe /t 5 >nul
exit /b
:baslat
echo %1| findstr /b "emulator-" >nul && exit /b
set BULUNDU=1
"%ADB%" -s %1 shell pm path tr.kopru.makro | findstr "package:" >nul || call :kur %1
"%ADB%" -s %1 shell "kill $(pidof makro_motor) 2>/dev/null; sleep 0.5; CLASSPATH=$(pm path tr.kopru.makro | cut -d: -f2) setsid nohup app_process / --nice-name=makro_motor tr.kopru.makro.Motor >/data/local/tmp/makro_kopru.log 2>&1 </dev/null &"
echo Tamam: motor çalışıyor. Kabloyu çıkarabilirsin.
exit /b
:kur
echo Makro Köprü kuruluyor...
"%ADB%" -s %1 install "%~dp0MakroKopru.apk" && "%ADB%" -s %1 shell am start --display 0 -n tr.kopru.makro/.MainActivity >nul
%SystemRoot%\System32\timeout.exe /t 2 >nul
exit /b
