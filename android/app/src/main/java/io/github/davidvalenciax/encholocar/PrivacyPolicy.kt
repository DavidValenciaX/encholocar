package io.github.davidvalenciax.encholocar

/** Texto local de la política: se puede consultar sin conexión y sin pedir imágenes. */
object PrivacyPolicy {
    const val ICON = "🔒"
    const val OPEN = "Privacidad"
    const val TITLE = "Política de privacidad"
    const val CLOSE = "Volver al juego"
    const val UPDATED = "Última actualización: 26 de diciembre de 2026"
    const val RESPONSIBLE = "Oscar David Valencia"
    const val CONTACT_EMAIL = "davidvalencia0526@gmail.com"
    const val ADDRESS = "Bogotá D.C., Colombia"
    const val PHONE = "+57 317 374 3023"

    data class Section(val title: String, val body: String)

    val sections = listOf(
        Section(
            "Responsable y contacto",
            "Encholocar es un juego desarrollado por $RESPONSIBLE, responsable del tratamiento de los datos " +
                "descrito en esta política, con domicilio y dirección en $ADDRESS, y teléfono $PHONE. Para consultas " +
                "sobre privacidad y solicitudes relacionadas con tus datos, puedes escribir a $CONTACT_EMAIL.",
        ),
        Section(
            "Datos de partida y almacenamiento local",
            "La partida (el nivel por el que vas, las estrellas y la racha) se guarda solo en tu dispositivo, para " +
                "seguir donde lo dejaste al volver a abrir el juego. " +
                "Los fondos y las texturas descargados se guardan en el almacenamiento interno de la app para reutilizarlos. " +
                "Las peticiones de imágenes incluyen el número de nivel y el tipo de imagen, pero no el detalle de tus " +
                "tiros ni tus estrellas.\n\n" +
                "Los archivos de la app no se incluyen en las copias de seguridad de Android ni en las transferencias " +
                "entre dispositivos: si cambias de móvil, la partida empieza de cero y las imágenes se vuelven a descargar.",
        ),
        Section(
            "Conexiones y registros técnicos",
            "El juego se conecta a nuestro servidor para descargar imágenes del nivel actual y preparar las de los " +
                "siguientes niveles. Al hacerlo, el servicio recibe tu dirección IP y datos técnicos de la conexión, " +
                "como el nivel y el tipo de imagen solicitados. Los usamos solo para entregarte la imagen en ese momento: " +
                "no guardamos un registro de cada petición ni tu dirección IP. El servidor sí guarda avisos técnicos, " +
                "como qué imagen se generó o qué proveedor falló, que no incluyen tu dirección IP ni datos de tu dispositivo. " +
                "Cloudflare, que presta la red, trata la conexión para entregarla y protegerla de abusos. " +
                "No pedimos permisos de ubicación, cámara, micrófono ni contactos.",
        ),
        Section(
            "Fondos y proveedores",
            "Cloudflare aloja el servidor, almacena las imágenes compartidas y presta el servicio de generación de imágenes. " +
                "Black Forest Labs puede generar imágenes como proveedor de reserva. Las imágenes se comparten entre " +
                "jugadores y se crean a partir de descripciones y bocetos preparados por el juego. " +
                "No enviamos a los modelos fotos, textos personales ni el historial de tiros del jugador.\n\n" +
                "Antes de guardarse y mostrarse, cada imagen nueva la revisa automáticamente un modelo de visión de " +
                "Cloudflare para descartar contenido inapropiado. Ese modelo solo recibe la imagen y lo que debería " +
                "mostrar, sin ningún dato del jugador.\n\n" +
                "Los servicios de Cloudflare utilizan infraestructura internacional, por lo que pueden tratar datos " +
                "en países distintos al tuyo.",
        ),
        Section(
            "Anuncios",
            "El juego muestra anuncios de Google AdMob, un servicio de Google: una franja fija en la parte de arriba, " +
                "de vez en cuando un anuncio a pantalla completa al pasar de nivel y, solo si eliges verlo, un anuncio " +
                "con recompensa para seguir en el mismo nivel después de quedarte sin intentos. No damos nada a cambio " +
                "de pulsar un anuncio.\n\n" +
                "Todas las peticiones de anuncios se marcan como dirigidas a menores y por debajo de la edad de " +
                "consentimiento, y solo admiten anuncios aptos para todos los públicos. Por eso Google no muestra " +
                "anuncios personalizados ni de remarketing. La app tampoco tiene acceso al identificador de publicidad " +
                "del dispositivo: le quitamos ese permiso.\n\n" +
                "Para elegir y entregar los anuncios, contar cuándo se ven o se pulsan, analizar su funcionamiento y " +
                "prevenir el fraude, el SDK de Google Mobile Ads recopila y envía a Google: tu dirección IP, con la que " +
                "puede estimar tu ubicación aproximada; el uso de la app y de los anuncios, como cuándo la abres, los " +
                "toques y los vídeos que ves; datos de rendimiento y de fallos de la app y del SDK; datos técnicos, " +
                "como el modelo, la versión de Android y el idioma; y un identificador de la instalación llamado " +
                "app set ID, que no es el de publicidad, además de otros identificadores del dispositivo cuando " +
                "corresponda. No le enviamos el nivel, las estrellas ni ningún otro dato " +
                "de tu partida. Google trata estos datos según su propia política de privacidad " +
                "(policies.google.com/privacy) y puede hacerlo en países distintos al tuyo.",
        ),
        Section(
            "Reportes de imágenes",
            "Con el botón Reportar imagen puedes avisarnos de una imagen ofensiva o inapropiada. El aviso solo dice " +
                "qué imagen es: el nivel y si es el fondo o los materiales de los obstáculos. En el servidor guardamos, " +
                "junto a esa imagen, el número de avisos que ha recibido y el día del último, sin tu dirección IP ni " +
                "datos de tu dispositivo. La imagen se oculta en tu dispositivo al momento. Revisamos los avisos para " +
                "sustituir las imágenes que no deban estar en el juego.",
        ),
        Section(
            "Niños y menores de edad",
            "Encholocar está pensado para jugadores de todas las edades, también niños. No pedimos a nadie su nombre, " +
                "su edad, su correo ni otros datos personales: no hay cuentas, chat ni forma de compartir información con " +
                "otros jugadores, y la app no incluye herramientas de analítica propias. Los anuncios que muestra van marcados como " +
                "dirigidos a menores: no son personalizados y solo son aptos para todos los públicos.\n\n" +
                "Desde el juego solo llega al servidor lo descrito en esta política: la dirección IP y los datos técnicos " +
                "de cada conexión, que usamos para entregar las imágenes y no guardamos, y los reportes de imágenes, que " +
                "no dicen quién los envía. No creamos perfiles de ningún jugador. La dirección IP que recibe nuestro servidor solo sirve al funcionamiento interno del servicio (entregar " +
                "las imágenes, mantener el servidor y protegerlo de abusos): no la usamos para identificar, contactar ni " +
                "crear perfiles de nadie, ni para mostrar publicidad, ni la compartimos con otros fines. Lo que recibe Google para los anuncios se explica en Anuncios. Cada imagen nueva se revisa antes de " +
                "mostrarse para que sea apta para todas las edades, y cualquiera puede reportar una que no lo sea.\n\n" +
                "Si eres madre, padre o tutor y crees que un menor nos ha enviado datos personales, por ejemplo en un " +
                "correo, escríbenos a $CONTACT_EMAIL y los borraremos.",
        ),
        Section(
            "Finalidad y protección de los datos",
            "Utilizamos los datos técnicos para entregar las imágenes, mantener el servicio, resolver fallos y " +
                "prevenir abusos. La app no requiere una cuenta ni utiliza herramientas de analítica propias. Los anuncios los " +
                "elige y entrega Google AdMob, sin datos de tu partida, como se explica en Anuncios. No vendemos datos del jugador. Las imágenes se solicitan mediante HTTPS " +
                "y los archivos locales se guardan en el espacio interno de la app.",
        ),
        Section(
            "Conservación y eliminación",
            "Los archivos locales se conservan hasta que se sustituyen, borras los datos de Encholocar desde los ajustes " +
                "de Android o desinstalas la app.\n\n" +
                "Los avisos técnicos del servidor se conservan hasta siete días y no contienen datos que te identifiquen. " +
                "Los reportes de imágenes se conservan hasta que revisamos la imagen. " +
                "Las imágenes compartidas se conservan hasta que " +
                "se actualizan o eliminan y no se guardan como imágenes personales de cada jugador.\n\n" +
                "Si nos escribes por correo, utilizaremos tu dirección y el contenido del mensaje para atender tu consulta. " +
                "Conservaremos esa correspondencia durante el tiempo necesario para responder y cumplir las obligaciones " +
                "legales aplicables.",
        ),
        Section(
            "Tus opciones y derechos",
            "Puedes solicitar información sobre el tratamiento de tus datos y ejercer los derechos de acceso, " +
                "rectificación, supresión u otros que reconozca la legislación aplicable escribiendo a $CONTACT_EMAIL. " +
                "Para atender una solicitud, podemos pedir la información mínima necesaria para verificarla y localizar " +
                "los datos a los que se refiere. No necesitas crear una cuenta para consultar esta política o contactarnos.\n\n" +
                "Tratamos los datos conforme a la Ley 1581 de 2012 de Colombia y sus normas reglamentarias, entre ellas " +
                "el Decreto 1377 de 2013, hoy incluido en el Decreto 1074 de 2015. Como titular puedes conocer, actualizar " +
                "y rectificar tus datos, ser informado del uso que les damos, revocar tu autorización o pedir que los " +
                "suprimamos, y acceder a ellos gratis.\n\n" +
                "Para entregarte las imágenes hace falta tratar tu dirección IP en el momento de cada conexión. Al " +
                "descargar y usar el juego autorizas ese tratamiento, tal como lo describe esta política, mediante una " +
                "conducta inequívoca, como permite el Decreto 1377 de 2013. Si el jugador es un niño, niña o adolescente, " +
                "esa autorización la da su madre, padre o representante legal. Puedes revocarla en cualquier momento " +
                "desinstalando el juego: desde entonces no llega ningún dato tuyo a nuestro servidor ni a Google para los " +
                "anuncios.\n\n" +
                "Para hacer una consulta o un reclamo, escríbenos a $CONTACT_EMAIL con tu identificación, la descripción " +
                "de lo que pides y dónde quieres recibir la respuesta. Respondemos las consultas en un máximo de " +
                "10 días hábiles desde que las recibimos; si no es posible, te diremos el motivo y la fecha de respuesta, " +
                "que no pasará de otros 5 días hábiles. Los reclamos, por ejemplo para corregir o suprimir datos, los " +
                "atendemos en un máximo de 15 días hábiles, prorrogables hasta 8 días hábiles más si te avisamos del " +
                "motivo. Si un reclamo llega incompleto, te pediremos lo que falta en los 5 días siguientes; si pasan " +
                "dos meses sin que lo completes, entenderemos que has desistido.\n\n" +
                "Si no estás conforme con la respuesta, después de haber hecho tu consulta o reclamo ante nosotros " +
                "puedes presentar una queja ante la Superintendencia de Industria y Comercio (SIC), la autoridad de " +
                "protección de datos personales en Colombia.",
        ),
        Section(
            "Vigencia y actualizaciones",
            "Esta política está vigente desde el 26 de diciembre de 2026. Los datos descritos se tratan mientras el " +
                "juego esté disponible, con los plazos de conservación indicados en esta política, y la base de datos " +
                "tiene la misma vigencia.\n\n" +
                "Actualizaremos este texto cuando cambie el tratamiento de datos del juego. La fecha de actualización " +
                "aparece al principio. Puedes consultar la política desde el botón Privacidad del juego, también sin conexión.",
        ),
    )
}
