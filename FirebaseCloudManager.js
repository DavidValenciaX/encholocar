const functions = require('firebase-functions');
const admin = require('firebase-admin');
const axios = require('axios'); // Para llamar a la API de DALL-E, Midjourney, etc.

admin.initializeApp();

// Función que se activa mediante un llamado HTTP (o Callable desde Unity/Android)
// Se llama cuando el jugador ha superado de manera verificada un nivel.
exports.onStageCompleted = functions.https.onCall(async (data, context) => {   
    const uid = context.auth.uid;
    const stageId = data.stageId; // Ej: 75

    if (!uid) {
        throw new functions.https.HttpsError('unauthenticated', 'El usuario debe estar autenticado');
    }

    // Usar una transacción para evitar "Race Conditions" (cuando dos usuarios pasan el nivel al mismo milisegundo)
    const stageRef = admin.firestore().collection('stages').doc(stageId.toString());

    return admin.firestore().runTransaction(async (transaction) => {
        const stageDoc = await transaction.get(stageRef);

        if (!stageDoc.exists || !stageDoc.data().discovered) {
            // ¡Es el PRIMER DESCUBRIDOR del nivel!

            // 1. Llamar a la IA Generadora de Imágenes (ej. DALL-E)
            let imageUrl = await generateAIImageForStage(stageId);

            // 2. Marcar el stage como descubierto
            const stageData = {
                discovered: true,
                discoveredBy: uid,
                discoveredAt: admin.firestore.FieldValue.serverTimestamp(),
                backgroundUrl: imageUrl
            };

            transaction.set(stageRef, stageData, { merge: true });

            return {
                success: true,
                isFirstDiscoverer: true,
                backgroundUrl: imageUrl,
                message: "¡Felicidades! Eres el primer explorador de este nivel."
            };
        } else {
            // El nivel ya había sido descubierto, retornamos la imagen guardada a este usuario
            return {
                success: true,
                isFirstDiscoverer: false,
                backgroundUrl: stageDoc.data().backgroundUrl
            };
        }
    });
});

// Función de ayuda simulada para generar la imagen
async function generateAIImageForStage(stageId) {
    const OPENAI_API_KEY = process.env.OPENAI_API_KEY; // SEGURO: La key vive en Cloud Functions, nunca en la app
    
    /* Ejemplo de llamado real a OpenAI DALLE-3:
    const response = await axios.post('https://api.openai.com/v1/images/generations', {
        model: "dall-e-3",
        prompt: `Un paisaje surrealista alienígena con agujeros negros, estilo arte digital, ambientado en el nivel de dificultad ${stageId}`,
        n: 1,
        size: "1024x1024"
    }, {
        headers: {
            'Authorization': `Bearer ${OPENAI_API_KEY}`
        }
    });
    return response.data.data[0].url; // <- En producción, aquí descargarías esta URL y la guardarías en Firebase Storage para asegurar persistencia, luego retornas la URL del Storage.
    */
    
    return "https://url-del-storage.com/imagen.png";
}
