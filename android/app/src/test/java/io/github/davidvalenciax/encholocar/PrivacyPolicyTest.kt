package io.github.davidvalenciax.encholocar

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyPolicyTest {
    private val text = PrivacyPolicy.sections.joinToString("\n") { it.body }

    @Test
    fun `identifica al responsable y ofrece contacto para ejercer los derechos`() {
        assertTrue(text, "Oscar David Valencia" in text)
        assertTrue(text, "davidvalencia0526@gmail.com" in text)
        listOf("acceso", "rectificación", "supresión").forEach { assertTrue(text, it in text) }
        assertFalse(text, "pendiente de completar" in text.lowercase())
    }

    @Test
    fun `explica la conexion las imagenes compartidas y los proveedores sin prometer ausencia de datos`() {
        listOf("dirección IP", "número de nivel", "Cloudflare", "Black Forest Labs", "HTTPS", "países distintos").forEach {
            assertTrue("La política debe explicar $it", it in text)
        }
        assertTrue(text, "se comparten entre jugadores" in text)
        assertTrue(text, "no el detalle de tus tiros ni tus estrellas" in text)
        assertFalse(text, "no recogemos datos" in text.lowercase())
    }

    @Test
    fun `identifica al responsable con domicilio direccion y telefono como pide el Decreto 1377`() {
        val section = PrivacyPolicy.sections.single { it.title == "Responsable y contacto" }.body
        listOf(
            PrivacyPolicy.RESPONSIBLE, "domicilio y dirección en", PrivacyPolicy.ADDRESS,
            "teléfono", PrivacyPolicy.PHONE, PrivacyPolicy.CONTACT_EMAIL,
        ).forEach { assertTrue("La sección del responsable debe incluir $it: $section", it in section) }
        assertTrue(PrivacyPolicy.ADDRESS, "Bogotá" in PrivacyPolicy.ADDRESS && "Colombia" in PrivacyPolicy.ADDRESS)
        assertTrue(PrivacyPolicy.PHONE, PrivacyPolicy.PHONE.startsWith("+57 "))
    }

    @Test
    fun `distingue borrar datos locales de los avisos del servidor`() {
        listOf("desinstalas", "hasta siete días", "no contienen datos que te identifiquen").forEach {
            assertTrue("La política debe explicar $it", it in text)
        }
    }

    @Test
    fun `dice que la app no entra en las copias de seguridad de Android`() {
        // Lo garantizan el manifiesto y data_extraction_rules.xml (ver BackupRulesTest)
        listOf(
            "no se incluyen en las copias de seguridad de Android ni en las transferencias entre dispositivos",
            "se vuelven a descargar",
        ).forEach { assertTrue("La política debe explicar $it", it in text) }
        assertFalse(text, "Android puede incluir archivos de la app en copias de seguridad" in text)
        assertFalse(text, "borrar la app no elimina por sí solo una copia de seguridad" in text)
    }

    @Test
    fun `explica que la ip solo sirve al funcionamiento interno del servicio`() {
        val section = PrivacyPolicy.sections.single { it.title == "Niños y menores de edad" }.body
        listOf(
            "funcionamiento interno del servicio", "no la usamos para identificar, contactar ni crear perfiles",
            "ni para mostrar publicidad", "ni la compartimos con otros fines",
        ).forEach { assertTrue("La sección de menores debe explicar $it: $section", it in section) }
    }

    @Test
    fun `explica como se da y se revoca la autorizacion, tambien la de los menores`() {
        val section = PrivacyPolicy.sections.single { it.title == "Tus opciones y derechos" }.body
        listOf(
            "conducta inequívoca", "madre, padre o representante legal", "Puedes revocarla",
            "desinstalando el juego",
        ).forEach { assertTrue("La sección de derechos debe explicar $it: $section", it in section) }
    }

    @Test
    fun `dice desde cuando esta vigente la politica y cuanto dura la base de datos`() {
        val section = PrivacyPolicy.sections.single { it.title == "Vigencia y actualizaciones" }.body
        listOf(
            "vigente desde el 26 de diciembre de 2026", "mientras el juego esté disponible",
            "plazos de conservación",
        ).forEach { assertTrue("La sección de vigencia debe explicar $it: $section", it in section) }
    }

    @Test
    fun `dice que el servidor no guarda la ip ni un registro de cada peticion`() {
        listOf("no guardamos un registro de cada petición ni tu dirección IP", "no incluyen tu dirección IP").forEach {
            assertTrue("La política debe explicar $it", it in text)
        }
        assertFalse(text, "Cloudflare puede registrar estos datos" in text)
    }

    @Test
    fun `explica la revision automatica de cada imagen nueva`() {
        listOf("revisa automáticamente", "contenido inapropiado").forEach {
            assertTrue("La política debe explicar $it", it in text)
        }
    }

    @Test
    fun `explica que guarda un reporte, que se oculta la imagen y hasta cuando se conserva`() {
        val section = PrivacyPolicy.sections.single { it.title == "Reportes de imágenes" }.body
        listOf(
            ImageReport.OPEN, "qué imagen es", "número de avisos", "día del último",
            "sin tu dirección IP ni datos de tu dispositivo", "se oculta en tu dispositivo",
        ).forEach { assertTrue("La sección de reportes debe explicar $it", it in section) }
        assertTrue(text, "Los reportes de imágenes se conservan hasta que revisamos la imagen" in text)
    }

    @Test
    fun `explica que el juego es para todas las edades y que no pide datos a los menores`() {
        val section = PrivacyPolicy.sections.single { it.title == "Niños y menores de edad" }.body
        listOf(
            "todas las edades", "también niños", "No pedimos a nadie su nombre, su edad, su correo",
            "no hay cuentas, chat", "no incluye herramientas de analítica", "dirigidos a menores",
            "no son personalizados",
            "no guardamos", "no dicen quién los envía", "No creamos perfiles", "apta para todas las edades",
            "madre, padre o tutor", PrivacyPolicy.CONTACT_EMAIL, "los borraremos",
        ).forEach { assertTrue("La sección de menores debe explicar $it: $section", it in section) }
    }

    @Test
    fun `explica los anuncios, a quien van dirigidos y que datos recibe Google`() {
        val section = PrivacyPolicy.sections.single { it.title == "Anuncios" }.body
        listOf(
            "Google AdMob", "franja fija en la parte de arriba", "pantalla completa al pasar de nivel",
            "solo si eliges verlo", "dirigidas a menores", "edad de consentimiento", "aptos para todos los públicos",
            "no muestra anuncios personalizados ni de remarketing", "identificador de publicidad",
            "dirección IP", "No le enviamos el nivel, las estrellas", "policies.google.com/privacy", "países distintos",
        ).forEach { assertTrue("La sección de anuncios debe explicar $it: $section", it in section) }
        // Lo que dice la sección lo garantiza el código (AdsTest, AdMobTest)
        assertTrue(Ads.AUDIENCE.childDirected && Ads.AUDIENCE.underAgeOfConsent)
        assertTrue(Ads.AUDIENCE.maxContentRating == "G")
    }

    @Test
    fun `dice todos los tipos de datos que recopila el SDK de anuncios`() {
        // Los que declara Google para el formulario Seguridad de los datos (store/formularios-play.md)
        val section = PrivacyPolicy.sections.single { it.title == "Anuncios" }.body
        listOf(
            "ubicación aproximada", "cuándo la abres", "los toques", "vídeos", "rendimiento", "fallos",
            "app set ID", "no es el de publicidad", "otros identificadores del dispositivo",
        ).forEach { assertTrue("La sección de anuncios debe decir $it: $section", it in section) }
        // Quien no tiene analítica es el juego: el SDK de anuncios sí mide lo suyo
        Regex("herramientas de analítica").findAll(text).forEach { m ->
            assertTrue("Falta aclarar que son propias", text.startsWith(" propias", m.range.last + 1))
        }
    }

    @Test
    fun `dice que la partida se guarda en el dispositivo y no pasa a otro movil`() {
        val section = PrivacyPolicy.sections.single { it.title == "Datos de partida y almacenamiento local" }.body
        listOf("se guarda solo en tu dispositivo", "seguir donde lo dejaste", "si cambias de móvil, la partida empieza de cero")
            .forEach { assertTrue("Debe explicar $it: $section", it in section) }
    }

    @Test
    fun `ya no dice que la app no tenga anuncios`() {
        listOf("no incluye anuncios", "no utiliza herramientas de analítica publicitaria").forEach {
            assertFalse("La política no debe decir $it", it in text)
        }
        val rights = PrivacyPolicy.sections.single { it.title == "Tus opciones y derechos" }.body
        assertTrue(rights, "ni a Google para los anuncios" in rights)
    }

    @Test
    fun `cita la ley colombiana y explica los plazos de consultas y reclamos`() {
        val section = PrivacyPolicy.sections.single { it.title == "Tus opciones y derechos" }.body
        listOf(
            "Ley 1581 de 2012", "Decreto 1377 de 2013", "Decreto 1074 de 2015",
            "conocer, actualizar y rectificar", "revocar", "gratis",
            "10 días hábiles", "otros 5 días hábiles", "15 días hábiles", "8 días hábiles más",
            "incompleto", "en los 5 días siguientes", "dos meses", "desistido",
            "Superintendencia de Industria y Comercio", PrivacyPolicy.CONTACT_EMAIL,
        ).forEach { assertTrue("La sección de derechos debe explicar $it: $section", it in section) }
    }

    @Test
    fun `la fecha de actualizacion es la del ultimo cambio`() {
        assertTrue(PrivacyPolicy.UPDATED, "26 de diciembre de 2026" in PrivacyPolicy.UPDATED)
    }
}
