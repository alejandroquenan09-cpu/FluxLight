# Flux Light — Android

Proyecto independiente derivado del prototipo `luces_musica_v2`.

## Compilar
GitHub Actions ejecuta `assembleDebug` con Java 17 y Gradle 8.9. El APK se publica como artefacto `flux-light-apk`.

## Estructura actual
- **Music Sync:** captura de audio reproducido por otras apps (requiere permiso de captura de audio y acceso a notificaciones para metadatos).
- **Light Studio:** control manual, color, brillo, velocidad, efectos autónomos y escenas guardadas.
- **Devices:** estado y acceso al control BLE.
- **Settings:** calibración, temporizador y diagnóstico.

## Bluetooth
Se conserva la implementación BLE y el formato de comandos del proyecto base (familias de controladores tipo Lotus Lantern / ELK-BLEDOM). La detección por nombre y UUID es heurística: hay que verificarla con el controlador físico concreto. Evita controlar la tira desde Lotus Lantern y Flux Light al mismo tiempo.

## Análisis musical
El análisis calcula energía en 16 bandas, nivel RMS, transitorios y una estimación de tempo basada en pulsos detectados. El modo **Híbrido** mezcla respuesta a transitorios/bajos con energía sostenida de medios y agudos. Las bandas medias pueden reaccionar a voces e instrumentos, pero no identifican ni aíslan voces de forma independiente.

## Limitaciones conocidas
- No hay separación de fuentes (voz/batería/instrumentos).
- La tira RGB convencional recibe un color global; no puede mostrar efectos por píxel o segmentos independientes.
- El emparejamiento BLE, protocolo exacto y estabilidad deben probarse con el controlador real.
- Esta entrega aún no tiene validación física.

## Próxima fase
Validar conexión con el controlador, registrar canciones problemáticas, mejorar detección de ritmo/tempo y desarrollar patrones de Light Studio con controles específicos.
