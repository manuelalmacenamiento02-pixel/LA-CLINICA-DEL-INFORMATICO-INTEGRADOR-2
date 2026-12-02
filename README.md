# La Clínica del Informático

## Requisitos

- PostgreSQL 18 en ejecución y la base `clinica_informatica` creada.
- Java 25 (LTS) para el backend (instalador en `INSTALAR/jdk-25_windows-x64_bin.msi`). El script de inicio selecciona un JDK 25 instalado y configura `JAVA_HOME` para Maven; para compilar manualmente, selecciona también ese JDK en `JAVA_HOME`.
- Node.js y npm para Angular.
- Herramientas cliente de PostgreSQL (`pg_dump` y `pg_restore`) para generar y probar respaldos.

Flyway aplica automáticamente las migraciones pendientes al iniciar el backend.

## Inicio en Windows

Desde la carpeta raíz del proyecto, inicia el backend:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File ".\scripts\Start-Backend.ps1"
```

El script solicita la contraseña de PostgreSQL la primera vez y la guarda cifrada para el usuario actual de Windows. Para volver a guardarla, ejecuta el mismo comando con `-ActualizarClave`.

En otra terminal, inicia Angular:

```powershell
Set-Location ".\frontend"
npm.cmd install
npm.cmd start
```

Abre la URL local que muestre Angular. La configuración de proxy envía las solicitudes `/api` al backend en `localhost:8082`.

## Proveedores de IA y respaldos

El prediagnóstico usa Groq como proveedor principal y cambia a Gemini y luego OpenRouter si el proveedor anterior no está configurado, falla o devuelve una respuesta inválida. Los tres proveedores son opcionales; si no hay claves disponibles, el técnico puede continuar manualmente. `openai/gpt-oss-120b` está disponible en Groq, pero tiene costo por consumo: Groq solo se activa cuando se proporciona explícitamente `GROQ_API_KEY`. `openrouter/free` enruta a modelos gratuitos disponibles, cuya disponibilidad puede variar. Gemini usa `gemini-3.8-flash`. Los valores de ejemplo están en [.env.example](./.env.example); el script no carga un archivo `.env`.

En Windows, el script solicita cada clave faltante de forma oculta y la guarda cifrada con DPAPI para el usuario actual. También puedes establecer variables de entorno antes de iniciarlo; las claves heredadas se usan sin volver a solicitarlas. Para actualizarlas y volver a guardarlas cifradas, usa `-ActualizarClaveGroq`, `-ActualizarClaveGemini` o `-ActualizarClaveOpenRouter`. No pegues claves en el código, el frontend o el repositorio. El modelo de Groq y el proveedor primario se pueden cambiar mediante `GROQ_MODEL` y `AI_PROVIDER`; el timeout y el máximo de salida se controlan con `AI_TIMEOUT_MS` y `AI_MAX_OUTPUT_TOKENS`.

En Railway, configura `AI_PROVIDER`, `AI_FALLBACK_ENABLED` y las claves de los proveedores necesarios en las variables del servicio backend. Las claves permanecen únicamente en el entorno del backend; no las añadas a variables del frontend. La implementación conserva la configuración existente de PostgreSQL, puerto, Docker y proxy.

La generación administrativa de respaldos requiere `pg_dump` ejecutable por la cuenta del backend. Configura `PG_DUMP_PATH` si no está en `PATH`; opcionalmente configura `CLINICA_BACKUP_DIR` para cambiar la carpeta protegida de respaldos (por defecto, `%USERPROFILE%\clinica-backups`). Los respaldos se generan en formato custom y se pueden descargar desde la pantalla **Respaldos**. También se genera uno automáticamente cada día a las 02:00 UTC y se eliminan las copias completadas después de 30 días. Puedes ajustar el horario con `CLINICA_BACKUP_CRON`, la zona con `CLINICA_BACKUP_TIME_ZONE` y la retención con `CLINICA_BACKUP_RETENTION_DAYS`.

Solo un administrador puede restaurar un respaldo desde **Configuración**. Antes de reemplazar datos se verifica el SHA-256 y el catálogo del archivo, se genera una copia de seguridad previa, se bloquean temporalmente las solicitudes de la aplicación y se ejecuta `pg_restore` en una sola transacción. Flyway aplica las migraciones pendientes del respaldo. Si la migración falla, el backend intenta recuperar la copia previa. La restauración necesita `pg_restore` (configurable con `PG_RESTORE_PATH`) y almacenamiento persistente para la copia de seguridad previa.

En Railway, configura el servicio del backend para usar el directorio raíz `/backend`; el [Dockerfile](./backend/Dockerfile) instala `pg_dump` y `pg_restore` 18. Adjunta un volumen persistente al servicio en `/data/backups` y define `CLINICA_BACKUP_DIR=/data/backups`. Sin el volumen, los archivos locales del contenedor pueden perderse al redeplegar; las copias no sustituyen los respaldos administrados de PostgreSQL en Railway.

Prueba el procedimiento primero en una base de datos temporal siguiendo [database/README.md](./backend/database/README.md). La restauración sobre la base activa está disponible únicamente a un administrador, después de confirmar el reemplazo y generar una copia de seguridad previa; aun así, verifica que el respaldo sea el correcto antes de autorizarla.

## Módulos Sprint 6

Los indicadores, auditoría, respaldos y monitoreo requieren permisos administrativos. Los conteos y filtros de indicadores se calculan en el backend desde PostgreSQL; los eventos de auditoría son de solo lectura en la interfaz.

La suite de integración del backend solo se ejecuta si `DB_TEST_URL` apunta explícitamente a una base desechable cuyo nombre termina en `clinica_test`. No apuntes esa variable a la base de datos operativa.
