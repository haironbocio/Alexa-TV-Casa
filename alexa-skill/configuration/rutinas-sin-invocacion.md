# Cómo hablarle a tu Echo Dot SIN decir "abre control android"

Por arquitectura oficial de Amazon, una **Alexa Custom Skill** siempre requiere su nombre de invocación (`control android`), **pero la forma oficial, gratuita e instantánea de quitarlo** y decir directamente *"Alexa, pon YouTube"*, *"Alexa, pon Netflix"* o *"Alexa, cierra la app"* es mediante **Rutinas de Alexa** en tu celular (se configuran en 20 segundos cada una y nunca más vuelves a decir "control android").

---

## Cómo crear cada Rutina en la app de Alexa (en tu celular)

1. Abre la **app de Alexa** en tu teléfono.
2. Ve a **Más → Rutinas → botón (+)** arriba a la derecha.
3. En **Cuando ocurra esto**: elige **Voz** y escribe la frase natural que quieres decir (puedes añadir varias frases en la misma rutina).
4. En **Añadir acción**: elige **Personalizado** *(Custom)* y escribe el comando exacto hacia tu Skill.
5. Abajo en **Desde**: elige tu **Echo Dot** (o *El dispositivo con el que hablas*).
6. Pulsa **Guardar**.

---

## Tabla de Rutinas recomendadas (listo para copiar)

| Lo que tú dirás al Echo Dot (sin decir "control android") | Acción → **Personalizado** que pones en la Rutina |
|---|---|
| `pon youtube` *(o `abre youtube`)* | `dile a control android que abra youtube` |
| `pon netflix` *(o `abre netflix`)* | `dile a control android que abra netflix` |
| `pon disney` *(o `abre disney`)* | `dile a control android que abra disney plus` |
| `pon prime video` | `dile a control android que abra prime video` |
| `pon magis` *(o `abre magis tv`)* | `dile a control android que abra magis tv` |
| `pon kodi` | `dile a control android que abra kodi` |
| `pon chrome` | `dile a control android que abra chrome` |
| `cierra la app` *(o `sal de la app`)* | `dile a control android que cierre la aplicación` |
| `cierra youtube` | `dile a control android que cierre youtube` |
| `cierra todo` | `dile a control android que cierre todas las aplicaciones` |
| `sube el volumen de la tele` | `dile a control android que suba el volumen` |
| `baja el volumen de la tele` | `dile a control android que baje el volumen` |
| `pausa la tele` | `dile a control android que pause` |
| `vuelve al inicio` | `dile a control android que vuelva al inicio` |

> **¿Por qué es mejor esto que una Alexa Video/Smart Home Skill?**  
> Una Video/Smart Home Skill oficial de Amazon exige obligatoriamente **AWS Lambda + servidor OAuth 2.0** (no funciona directo con FastAPI) y solo soporta una lista cerrada de apps aprobadas por Amazon (no permite abrir Kodi, Magis TV, AirScreen, ni cerrar apps). Con **Custom Skill + Rutinas**, dices frases 100 % naturales sin decir `"control android"` y controlas **cualquier app instalada** en tu TV Box.
