/*!
 * Planificador por presupuesto de Stackline.
 *
 * Uso, en la página de la empresa (un bloque fijo, no una burbuja):
 *   <div id="planificador"></div>
 *   <script src="https://AGENTES/v1/planner/embed.js" data-key="pk_..."
 *           data-target="#planificador" data-lang="es" async></script>
 *
 * Opcionales: data-lang="es|en" (por defecto, el del navegador) y
 * data-accent="#RRGGBB" (gana sobre el color configurado en la consola).
 * Sin data-target, el bloque se inserta justo después del script.
 *
 * Sin dependencias y dentro de un Shadow DOM: no hereda ni pisa los estilos
 * del sitio (solo la tipografía). El diseño se guarda en este navegador
 * (localStorage) y en el servidor los días que diga la empresa.
 */
(function () {
  'use strict';

  var script = document.currentScript;
  if (!script) {
    var todos = document.querySelectorAll('script[data-key][src*="embed.js"]');
    script = todos[todos.length - 1];
  }
  if (!script || window.__stacklinePlanner) return;
  window.__stacklinePlanner = true;

  var KEY = script.getAttribute('data-key') || '';
  var BASE = script.src.replace(/\/embed\.js(\?.*)?$/, '');
  var LANG = (script.getAttribute('data-lang') || navigator.language || 'es').slice(0, 2) === 'en' ? 'en' : 'es';
  var ACCENT = /^#[0-9a-f]{6}$/i.test(script.getAttribute('data-accent') || '') ? script.getAttribute('data-accent') : null;
  var STORE = 'stackline-planner:' + KEY;
  var MAX_HIST = 40;
  /** Marca de lo que se arrastra desde la misma página (traeArchivo). */
  var DE_LA_PAGINA = 'application/x-stackline-pagina';

  var T = {
    es: {
      title: 'Planificador de proyectos', note: 'Precios totales estimados · un asesor confirma la cotización final',
      budget: '¿Cuánto quieres invertir?', budgetHint: 'Monto total de tu proyecto', project: 'Catálogo',
      placeholderFirst: 'Cuéntanos tu idea…', placeholder: 'Pide un cambio…',
      placeholderMeasures: 'Medidas (largo × fondo)…',
      send: 'Enviar', typing: 'Escribiendo…', tinoName: 'Tino', online: 'Responde en segundos', hello: '¿Qué te gustaría construir? Cuéntame tu idea y armo tu propuesta con precios reales.',
      noChat: 'Elige el tipo de proyecto y arma tu propuesta; luego prueba los cambios rápidos.', firstOption: 'Armar mi propuesta',
      fits: 'Encaja · te sobran {m}', tight: 'Justo en tu presupuesto', over: 'Se pasa por {m}', review: 'Un asesor confirma el precio',
      created: 'Listo, armé tu propuesta: {t}. {s}.',
      createdReview: 'Listo, armé tu propuesta. Un asesor confirma su precio.',
      kept: 'Tus diseños se guardan {n} días', renders: '{u} de {n} renders de este diseño',
      contact: 'Contactar a un asesor de ventas', contactHint: 'Se abre WhatsApp con tu diseño ya escrito',
      reset: 'Empezar de nuevo', resetTitle: '¿Empezar un diseño nuevo?', resetBody: 'Se borrará la propuesta y la conversación de esta pantalla.', cancel: 'Cancelar',
      error: 'No pude completar eso. Intenta de nuevo.', offline: 'Sin conexión. Revisa tu internet.', wait: 'Vas muy rápido. Intenta en {n} s.',
      optionLabel: 'Tu propuesta',
      photo: 'Foto de tu espacio', photoAdd: 'Sube una foto de tu espacio', photoHint: 'Opcional: el render sale sobre ella',
      photoErr: 'No pude subir la foto. Intenta de nuevo.', photoType: 'Solo fotos JPG, PNG o WEBP.', photoRemove: 'Quitar foto',
      attach: 'Adjuntar una foto de tu espacio',
      renderHere: 'Tu render aparece aquí', renderHint: 'Confirma los detalles y toca «Ver render».', renderHintFirst: 'Aparece cuando armes tu propuesta.',
      // Tino flotante mientras se espera: la primera frase dice qué pasa; las demás se turnan (la empresa puede poner las suyas).
      thinkFirst: 'Leyendo tu mensaje…', waitLong: 'Me está tomando un poquito más, sigo en eso…',
      thinkPhrases: ['Mmm, déjame pensar…', 'Tomando nota de lo que pides…', 'Sacando el metro…', 'Imaginando cómo quedaría…', 'Afilando el lápiz…', 'Dándole vueltas a tu idea…', 'Me gusta por dónde va esto…', 'Ordenando las ideas…'],
      renderPhrases: ['Acomodando la luz…', 'Buscando el mejor ángulo…', 'Mezclando los colores…', 'Poniendo cada cosa en su lugar…', 'Un toque aquí, otro allá…', 'Cuidando los detalles…', 'Dando un paso atrás para verlo mejor…', 'Ya quiero que lo veas…'],
      renderWait: 'Preparando tu render…', renderWaitHint: 'Tarda unos segundos.', renderFail: 'No pude generar el render. Intenta de nuevo.',
      pillFits: 'te sobran {m}', pillTight: 'justo en tu presupuesto', pillOver: 'se pasa por {m}',
      pillRequest: '+ cambio por confirmar',
      backChip: 'Volver al presupuesto: {c} ({t})', closerChip: 'Acercarte al presupuesto: {c} ({t})',
      seeRender: 'Ver render', retry: 'Reintentar', anotherRenderLeft: 'Otra imagen (quedan {n})',
      helloImage: '¡Ya tengo la foto! Cuéntame qué te gustaría construir ahí y armo tu propuesta con precios reales.',
      photoHintMain: 'El render sale sobre ella', placeholderReply: 'Escribe tu respuesta…',
      illustrative: 'Render ilustrativo', renderAlt: 'Render ilustrativo de tu propuesta',
      renderNone: 'Ya usaste los {n} renders de este diseño. Puedes seguir ajustando tu propuesta; un asesor ve los cambios.',
      loadingProducts: 'Cargando productos…', noProducts: 'Por ahora no hay productos en esta categoría.',
      perUnit: '{p} / {u}', priceTbd: 'Precio por confirmar', measures: 'Medidas de tu espacio',
      length: 'Largo (m)', depth: 'Fondo (m)', qty: 'Cantidad', areaIs: 'Área: {a} m²',
      build: 'Armar mi propuesta', rebuild: 'Probar estas medidas', rebuildQty: 'Probar esta cantidad', reference: 'Foto del catálogo', lastImage: 'Tu última imagen',
      badNumber: 'Escribe medidas mayores que cero.',
      powered: 'Con tecnología de Corvex',
      viewFull: 'Ver imagen completa', close: 'Cerrar', zoomIn: 'Acercar', zoomOut: 'Alejar', fit: 'Ajustar a la pantalla',
      zoomHint: 'Rueda, pellizca o doble clic para acercar · arrastra para moverte · Esc para cerrar',
      markDraw: 'Marcar cambios en la imagen', markTitle: 'Marca lo que quieres cambiar',
      markHint: 'Dibuja sobre la imagen con el dedo o el mouse y escribe qué cambiarías en cada marca.',
      markCount1: '1 marca', markCountN: '{n} marcas', markDone: 'Listo', markDelete: 'Quitar marca',
      markOpen: 'Ver o editar la marca {n}', markWrite: 'Escribe el cambio',
      markPlaceholder: '¿Qué cambiarías aquí?', markUndo: 'Deshacer', markClear: 'Borrar todas', markRemove: 'Quitar la marca {n}',
      markKnown: '{t} ya lo sabe', markSaved: 'guardado', markSaving: 'guardando…', markLeave: 'Toca ✕ otra vez para salir sin guardar.',
      markMissing: 'Falta escribir qué cambiarías en la marca {n}: sin comentario no se guarda.', markMax: 'Puedes hacer hasta {n} marcas.',
      markLines: '¿Qué cambiarías en estos {n} lugares?', markGroup: 'Si va en varios lugares, dibuja las otras líneas antes de escribir.',
      markAddLine: 'Agregar línea', markAddHint: 'Dibuja la otra línea de la marca {n}.', markMaxLines: 'Escribe el comentario de la marca {n} para seguir dibujando.',
      markPlaces: '(en {n} lugares)',
      markMsg1: 'Marqué 1 cosa en la imagen{p}: {l}', markMsgN: 'Marqué {n} cosas en la imagen{p}: {l}', markOf: ' de {p}',
      markHide: 'Ocultar marcas', markShow: 'Mostrar marcas',
      seeRenderMarks: 'Ver render con tus marcas', anotherRenderMarks: 'Otra imagen con tus marcas (quedan {n})',
      startTitle: '¿Cómo quieres planificar tu proyecto?', startHint: 'Elige una forma de empezar. En todas ves precios reales.',
      modeCatalog: 'Planificar con catálogo', modeCatalogHint: 'Elige un producto del catálogo y arma tu propuesta con tus medidas.',
      modeChat: 'Planificar con chat', modeChatHint: 'Cuéntale tu idea a {n} y arma tu propuesta conversando.',
      modeImage: 'Planificar a partir de una imagen', modeImageHint: 'Sube una foto de tu espacio o de una idea que te guste y empieza desde ahí.',
      modeGo: 'Empezar', back: 'Volver',
      startHello: 'Hola, soy {n}. Te ayudo a planificar tu proyecto.',
      dropTitle: 'Suelta tu imagen aquí', dropHint: 'La usamos como foto de tu espacio para el render.',
      perkPrices: 'Precios reales del catálogo', perkRenders: 'Render ilustrativo de tu diseño', perkAdvisor: 'Un asesor te atiende por WhatsApp',
      imageTitle: 'Planifica a partir de una imagen', imageHint: 'Sube una foto del lugar donde va tu proyecto o de una idea que te guste.',
      imageDrop: 'Arrastra una imagen aquí o toca para elegirla', imageFormats: 'JPG, PNG o WEBP', imageChange: 'Cambiar imagen',
      imageStart: 'Empezar a planificar', imageUploading: 'Subiendo tu imagen…',
      imageBad: 'No pude leer esa imagen. Prueba con una foto JPG, PNG o WEBP.',
      pickTitle: 'Elige un producto del catálogo', pickHint: 'Después lo ajustamos a tus medidas y a tu presupuesto.',
      pickCats: 'Categorías', pickAll: 'Todo el catálogo', pickResults: 'Resultados para «{q}»',
      pickNone: 'Elige un producto para continuar', pickNext: 'Siguiente', pickOpening: 'Abriendo…', pickZoom: 'Ver la foto de {p}',
      pickTitleN: 'Elige hasta {n} productos', pickHintN: 'Los ves uno por uno en tu diseño y te quedas con el que más te guste.',
      pickNoneN: 'Marca un producto, o hasta {n} para compararlos', pickCount: '{u} de {n}', pickLater: 'En tu diseño eliges con cuál te quedas.',
      pickMax: 'Puedes comparar hasta {n} productos. Quita uno para agregar otro.', pickRemove: 'Quitar {p}', pickDone: 'Listo',
      cmpLabel: 'Productos que estás comparando', cmpSee: 'Elegir {p}', cmpChosen: 'Elegido', cmpAdd: 'Agregar', cmpAddLong: 'Agregar otro producto para comparar',
      cmpHello: 'Apartaste {n} productos. Ahora ves {p}: toca otra miniatura para cambiar de producto. Cuéntame qué le cambiarías y armo tu propuesta; si dudas entre ellos, pregúntame.',
      cmpHelloOne: 'Ahora ves {p}. Cuéntame qué le cambiarías y armo tu propuesta, o agrega otros productos para comparar.',
      cmpNow: 'Ahora ves {p}. Cuéntame qué le cambiarías y armo tu propuesta.',
      cmpNowDraw: 'Ahora ves {p}. Cuéntame qué le cambiarías, o márcalo con el lápiz, y armo tu propuesta.',
      cmpHelloNone: 'Agrega un producto del catálogo para empezar, o cuéntame qué te gustaría construir.',
      cmpDropTitle: '¿Quitar {p}?', cmpDropBody: 'Es el producto que elegiste: su propuesta deja de verse. Si lo eliges otra vez, vuelve.', cmpDropYes: 'Quitar',
      catTitle: 'Del catálogo', catAll: 'Ver todo', catClose: 'Cerrar el catálogo', catOpen: 'Ver el catálogo', catSearch: 'Buscar en el catálogo', catNone: 'Nada coincide con «{q}»', pickMsg: 'Me interesa: {p}',
      backOriginal: 'Volvemos a {p} como está en el catálogo, sin los cambios que llevabas.',
      backDraw: 'Marca con el lápiz lo que cambiarías o dímelo aquí; si prefieres lo que llevabas, te lo regreso.',
      backTell: 'Dime qué cambiarías; si prefieres lo que llevabas, te lo regreso.',
    },
    en: {
      title: 'Project planner', note: 'Estimated total prices · an advisor confirms the final quote',
      budget: 'How much do you want to invest?', budgetHint: 'Total amount for your project', project: 'Catalog',
      placeholderFirst: 'Tell us your idea…', placeholder: 'Ask for a change…',
      placeholderMeasures: 'Size (length × depth)…',
      send: 'Send', typing: 'Typing…', tinoName: 'Tino', online: 'Replies in seconds', hello: 'What would you like to build? Tell me your idea and I will put together your proposal with real prices.',
      noChat: 'Choose the project type and build your proposal; then try the quick changes.', firstOption: 'Build my proposal',
      fits: 'Fits · {m} to spare', tight: 'Right at your budget', over: '{m} over budget', review: 'An advisor confirms the price',
      created: 'Done, your proposal is ready: {t}. {s}.',
      createdReview: 'Done, your proposal is ready. An advisor confirms its price.',
      kept: 'Your designs are kept for {n} days', renders: '{u} of {n} renders for this design',
      contact: 'Contact a sales advisor', contactHint: 'WhatsApp opens with your design already written',
      reset: 'Start over', resetTitle: 'Start a new design?', resetBody: 'The proposal and conversation on this screen will be cleared.', cancel: 'Cancel',
      error: 'That did not go through. Please try again.', offline: 'You are offline. Check your connection.', wait: 'Too fast. Try again in {n} s.',
      optionLabel: 'Your proposal',
      photo: 'Photo of your space', photoAdd: 'Upload a photo of your space', photoHint: 'Optional: the render is drawn on it',
      photoErr: 'The photo could not be uploaded. Please try again.', photoType: 'Only JPG, PNG or WEBP photos.', photoRemove: 'Remove photo',
      attach: 'Attach a photo of your space',
      renderHere: 'Your render shows up here', renderHint: 'Confirm the details and tap “See render”.', renderHintFirst: 'It shows up once you build your proposal.',
      thinkFirst: 'Reading your message…', waitLong: 'This is taking me a little longer, still on it…',
      thinkPhrases: ['Hmm, let me think…', 'Taking note of what you want…', 'Getting my tape measure…', 'Picturing how it would look…', 'Sharpening my pencil…', 'Turning your idea over…', 'I like where this is going…', 'Putting my thoughts in order…'],
      renderPhrases: ['Setting up the light…', 'Finding the best angle…', 'Mixing the colors…', 'Putting everything in its place…', 'A touch here, a touch there…', 'Looking after the details…', 'Taking a step back to see it better…', 'I can’t wait for you to see it…'],
      renderWait: 'Preparing your render…', renderWaitHint: 'It takes a few seconds.', renderFail: 'The render could not be made. Please try again.',
      pillFits: '{m} to spare', pillTight: 'right at your budget', pillOver: '{m} over budget',
      pillRequest: '+ change to be confirmed',
      backChip: 'Back to budget: {c} ({t})', closerChip: 'Closer to budget: {c} ({t})',
      seeRender: 'See render', retry: 'Retry',
      anotherRenderLeft: 'Another image ({n} left)',
      helloImage: 'Got the photo! Tell me what you would like to build there and I will put together your proposal with real prices.',
      photoHintMain: 'The render is drawn on it', placeholderReply: 'Type your answer…',
      illustrative: 'Illustrative render', renderAlt: 'Illustrative render of your proposal',
      renderNone: 'You used the {n} renders for this design. You can keep adjusting your proposal; an advisor sees the changes.',
      loadingProducts: 'Loading products…', noProducts: 'There are no products in this category yet.',
      perUnit: '{p} / {u}', priceTbd: 'Price to be confirmed', measures: 'Your space',
      length: 'Length (m)', depth: 'Depth (m)', qty: 'Quantity', areaIs: 'Area: {a} m²',
      build: 'Build my proposal', rebuild: 'Try these measures', rebuildQty: 'Try this quantity', reference: 'Catalog photo', lastImage: 'Your latest image',
      badNumber: 'Enter measures greater than zero.',
      powered: 'Powered by Corvex',
      viewFull: 'View full image', close: 'Close', zoomIn: 'Zoom in', zoomOut: 'Zoom out', fit: 'Fit to screen',
      zoomHint: 'Scroll, pinch or double-click to zoom · drag to move · Esc to close',
      markDraw: 'Mark changes on the image', markTitle: 'Mark what you want to change',
      markHint: 'Draw on the image with your finger or mouse and write what you would change at each mark.',
      markCount1: '1 mark', markCountN: '{n} marks', markDone: 'Done', markDelete: 'Remove mark',
      markOpen: 'View or edit mark {n}', markWrite: 'Describe the change',
      markPlaceholder: 'What would you change here?', markUndo: 'Undo', markClear: 'Clear all', markRemove: 'Remove mark {n}',
      markKnown: '{t} already knows', markSaved: 'saved', markSaving: 'saving…', markLeave: 'Tap ✕ again to leave without saving.',
      markMissing: 'Mark {n} still needs a comment: without one it is not saved.', markMax: 'You can make up to {n} marks.',
      markLines: 'What would you change in these {n} places?', markGroup: 'If it goes in several places, draw the other lines before writing.',
      markAddLine: 'Add line', markAddHint: 'Draw the other line of mark {n}.', markMaxLines: 'Write the comment for mark {n} to keep drawing.',
      markPlaces: '(in {n} places)',
      markMsg1: 'I marked 1 thing on the image{p}: {l}', markMsgN: 'I marked {n} things on the image{p}: {l}', markOf: ' of {p}',
      markHide: 'Hide marks', markShow: 'Show marks',
      seeRenderMarks: 'See render with your marks', anotherRenderMarks: 'Another image with your marks ({n} left)',
      startTitle: 'How do you want to plan your project?', startHint: 'Pick a way to start. You get real prices either way.',
      modeCatalog: 'Plan from the catalog', modeCatalogHint: 'Pick a product from the catalog and build your proposal with your measures.',
      modeChat: 'Plan by chatting', modeChatHint: 'Tell {n} your idea and build your proposal in a conversation.',
      modeImage: 'Plan from an image', modeImageHint: 'Upload a photo of your space or of an idea you like and start from there.',
      modeGo: 'Start', back: 'Back',
      startHello: 'Hi, I’m {n}. I’ll help you plan your project.',
      dropTitle: 'Drop your image here', dropHint: 'We use it as the photo of your space for the render.',
      perkPrices: 'Real catalog prices', perkRenders: 'Illustrative render of your design', perkAdvisor: 'An advisor follows up on WhatsApp',
      imageTitle: 'Plan from an image', imageHint: 'Upload a photo of the place where your project goes or of an idea you like.',
      imageDrop: 'Drag an image here or tap to choose one', imageFormats: 'JPG, PNG or WEBP', imageChange: 'Change image',
      imageStart: 'Start planning', imageUploading: 'Uploading your image…',
      imageBad: 'That image could not be read. Try a JPG, PNG or WEBP photo.',
      pickTitle: 'Choose a product from the catalog', pickHint: 'Next we fit it to your measures and your budget.',
      pickCats: 'Categories', pickAll: 'Full catalog', pickResults: 'Results for “{q}”',
      pickNone: 'Choose a product to continue', pickNext: 'Next', pickOpening: 'Opening…', pickZoom: 'View the photo of {p}',
      pickTitleN: 'Choose up to {n} products', pickHintN: 'You see them one by one in your design and keep the one you like most.',
      pickNoneN: 'Pick one product, or up to {n} to compare them', pickCount: '{u} of {n}', pickLater: 'You choose which one to keep in your design.',
      pickMax: 'You can compare up to {n} products. Remove one to add another.', pickRemove: 'Remove {p}', pickDone: 'Done',
      cmpLabel: 'Products you are comparing', cmpSee: 'Choose {p}', cmpChosen: 'Chosen', cmpAdd: 'Add', cmpAddLong: 'Add another product to compare',
      cmpHello: 'You set aside {n} products. You are now looking at {p}: tap another thumbnail to switch. Tell me what you would change and I will put together your proposal; if you are torn between them, ask me.',
      cmpHelloOne: 'You are now looking at {p}. Tell me what you would change and I will put together your proposal, or add other products to compare.',
      cmpNow: 'You are now looking at {p}. Tell me what you would change and I will put together your proposal.',
      cmpNowDraw: 'You are now looking at {p}. Tell me what you would change, or mark it with the pencil, and I will put together your proposal.',
      cmpHelloNone: 'Add a product from the catalog to start, or tell me what you would like to build.',
      cmpDropTitle: 'Remove {p}?', cmpDropBody: 'It is the product you chose: its proposal will no longer show. If you choose it again, it comes back.', cmpDropYes: 'Remove',
      catTitle: 'From the catalog', catAll: 'See all', catClose: 'Close the catalog', catOpen: 'Browse the catalog', catSearch: 'Search the catalog', catNone: 'Nothing matches “{q}”', pickMsg: 'I’m interested in: {p}',
      backOriginal: 'Back to {p} as it is in the catalog, without the changes you had.',
      backDraw: 'Mark what you would change with the pencil or tell me here; if you prefer what you had, I can bring it back.',
      backTell: 'Tell me what you would change; if you prefer what you had, I can bring it back.',
    },
  }[LANG];

  if (!/^pk_[A-Za-z0-9]{20,40}$/.test(KEY)) {
    console.warn('[Stackline] data-key inválida en el script del planificador.');
    return;
  }

  // ── estado ──────────────────────────────────────────────────────────────
  var config = null;
  /** Lo que devuelve el servidor: presupuesto, tipo, notas, opciones con su semáforo. */
  var estado = null;
  /** Lo de este navegador: la sesión, la conversación y las respuestas rápidas. */
  var local = leer();
  var ocupado = false;
  /** El presupuesto que escribió mientras había algo en curso: se guarda al terminar. */
  var presupuestoPendiente = null;
  // Lo que marcó mientras Tino respondía: se le cuenta al terminar.
  var marcasPorContar = null;
  /** Si está apretando un botón del planificador, y qué hacer al soltarlo. */
  var pulsando = false, trasSoltar = null;
  var escribiendo = false;
  // Entre que toca «Ver render» y que el servidor confirma que va en camino.
  var pidiendoRender = false;
  var aviso = null;
  /** Mientras un render está en camino se consulta el estado cada pocos segundos. */
  var consulta = null, consultaHasta = 0;
  // Las marcas sobre la imagen del escenario se pueden ocultar (solo en esta pantalla).
  var marcasOcultas = false;
  var MAX_LADO = 1600, CALIDAD = 0.82, CADA_MS = 3000, ESPERA_MAX_MS = 180000;
  // Cada cuánto cambia de pensamiento Tino y desde cuándo avisa que está tardando más.
  var PENSAR_MS = 2800, TARDA_MS = { mensaje: 20000, render: 45000 };
  /** Productos de cada categoría (la lista del servidor), mientras la página está abierta. */
  var productos = {}, cargando = {}, fallos = {};
  /**
   * Antes del planificador, el visitante elige cómo planificar (local.mode:
   * catálogo, chat o imagen). Con imagen hay un paso más: la elige aquí y se
   * sube como foto del diseño antes de abrir el planificador.
   */
  var pasoImagen = false, imagen = null, errorImagen = null, subiendo = false;
  /**
   * Con catálogo también hay un paso más: el catálogo a todo el ancho, por
   * categorías, para elegir el producto antes de abrir el planificador.
   * `cat` null: todo el catálogo. `marcados`: los que aparta (hasta
   * config.compareMax). `agregando`: ya está en el planificador y abrió el
   * catálogo para sumar otros. `fichas`: la tarjeta de cada producto, que se
   * conserva entre repintados (no se vuelven a pedir las fotos).
   */
  var pasoCatalogo = false;
  var vitrina = { cat: null, marcados: [], agregando: false, tope: false, abriendo: false, error: null, fichas: {}, vista: null };
  /** La plantilla de cada producto (/types/{code}): de ahí salen sus medidas por defecto. */
  var tipos = {}, pidiendoTipo = {};
  /**
   * El catálogo en el chat (el cajón «Del catálogo»): al planificar con catálogo
   * empieza desplegado; con chat o desde una imagen no está a la vista, pero
   * aparece filtrado cuando el visitante pregunta por las opciones.
   * Se abre al ENVIAR, no mientras escribe: por lo que dijo el mensaje (frases de
   * la consola o el nombre de un producto) o porque Tino lo puso en pantalla
   * (ambos en local.catalogo); o con la pestaña del borde izquierdo
   * (local.catAbierto: lo sacó a mano, o lo cerró con ×). `todoDe`: tocó «Ver todo» y recorre por categorías.
   */
  var todoDe = null, todosPedidos = false;

  function rid(n) {
    var abc = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';
    var bytes = new Uint8Array(n), out = '';
    if (window.crypto && window.crypto.getRandomValues) window.crypto.getRandomValues(bytes);
    else for (var i = 0; i < n; i++) bytes[i] = Math.floor(Math.random() * 256);
    for (var j = 0; j < n; j++) out += abc[bytes[j] % abc.length];
    return out;
  }
  function leer() {
    try { var s = JSON.parse(localStorage.getItem(STORE) || 'null'); if (s && typeof s === 'object') return s; } catch (e) { /* sin storage */ }
    return { session: null, messages: [], replies: [] };
  }
  function guardar() {
    try {
      local.messages = (local.messages || []).slice(-MAX_HIST);
      localStorage.setItem(STORE, JSON.stringify(local));
    } catch (e) { /* modo privado: el diseño vive solo en esta pestaña */ }
  }
  function f(plantilla, datos) {
    return plantilla.replace(/\{(\w+)\}/g, function (_, k) { return datos[k] == null ? '' : datos[k]; });
  }

  /** «Q 20,000»: el símbolo de la moneda de la empresa y centavos solo si los hay. */
  function dinero(v) {
    if (v == null || v === '') return '';
    var n = Number(v);
    var cur = (config && config.currency) || 'GTQ';
    var sim = cur === 'GTQ' ? 'Q' : cur === 'USD' ? '$' : cur;
    var entero = Math.abs(n - Math.round(n)) < 0.005;
    return sim + ' ' + n.toLocaleString('en-US', { minimumFractionDigits: entero ? 0 : 2, maximumFractionDigits: entero ? 0 : 2 });
  }
  function simbolo() {
    var cur = (config && config.currency) || 'GTQ';
    return cur === 'GTQ' ? 'Q' : cur === 'USD' ? '$' : cur;
  }

  function contraste(hex) {
    var m = /^#([0-9a-f]{6})$/i.exec(hex || '');
    if (!m) return '#ffffff';
    var n = parseInt(m[1], 16);
    var l = (0.299 * ((n >> 16) & 255) + 0.587 * ((n >> 8) & 255) + 0.114 * (n & 255)) / 255;
    return l > 0.62 ? '#1f1b17' : '#ffffff';
  }

  function mezclar(a, b, t) {
    var x = parseInt(a.slice(1), 16), y = parseInt(b.slice(1), 16);
    var c = [16, 8, 0].map(function (s) {
      var u = (x >> s) & 255, v = (y >> s) & 255;
      return Math.round(u + (v - u) * t);
    });
    return '#' + c.map(function (n) { return (n < 16 ? '0' : '') + n.toString(16); }).join('');
  }

  /**
   * Tino de cuerpo completo: el mismo personaje del chat web (widget.js), con
   * sus colores sacados del color del planificador. `id` distingue el filtro
   * del halo, porque en la página aparece más de una vez. La empresa elige en
   * la consola si va de blanco o de madera (config.tinoStyle).
   */
  function tino(color, id) {
    if (config && config.tinoStyle === 'wood') return tinoMadera(id);
    var ojo = ACCENT || mezclar(color, '#ffffff', 0.7);
    var marca = ACCENT ? mezclar(ACCENT, '#000000', 0.25) : color;
    var contorno = mezclar(color, '#000000', 0.35);
    var b = 'fill="#ffffff" stroke="' + contorno + '" stroke-width="1.6"';
    var halo = 'pl-halo-' + id;
    return '<svg viewBox="-6 -4 76 84" focusable="false" aria-hidden="true">' +
      '<defs><filter id="' + halo + '" x="-20%" y="-20%" width="140%" height="140%">' +
      '<feMorphology in="SourceAlpha" operator="dilate" radius="1.6" result="borde"/>' +
      '<feFlood flood-color="#F6F2EA"/><feComposite in2="borde" operator="in" result="halo"/>' +
      '<feMerge><feMergeNode in="halo"/><feMergeNode in="SourceGraphic"/></feMerge></filter></defs>' +
      '<g filter="url(#' + halo + ')"><g class="t-bob">' +
      '<rect x="24" y="61" width="6.5" height="13" rx="3.2" ' + b + '/>' +
      '<rect x="33.5" y="61" width="6.5" height="13" rx="3.2" ' + b + '/>' +
      '<g class="t-arm t-arm-l"><rect x="15" y="44" width="6" height="16" rx="3" ' + b + '/></g>' +
      '<g class="t-arm t-arm-r"><g class="t-wave"><rect x="43" y="44" width="6" height="16" rx="3" ' + b + '/></g></g>' +
      '<rect x="20.5" y="41" width="23" height="22" rx="8.5" ' + b + '/>' +
      '<path d="M12 4a8 8 0 1 1-8 8V4z" transform="translate(26.5 46.5) scale(.46)" fill="' + marca + '"/>' +
      '<g class="t-head">' +
      '<path d="M32 6a20 20 0 1 1-20 20V6z" ' + b + ' stroke-linejoin="round"/>' +
      '<rect x="18" y="15" width="28" height="20" rx="7" fill="#17151C"/>' +
      '<rect x="21" y="18" width="5" height="2.2" rx="1.1" fill="#3A3540"/>' +
      '<circle class="t-eye t-fb t-blink" cx="33" cy="25" r="3.6" fill="' + ojo + '"/>' +
      '</g></g></g></svg>';
  }

  /**
   * El mismo Tino (silueta, proporciones y gota del pecho) en madera de nogal:
   * vetas y brillo, base crema, brazos y pies de metal y una pantalla celeste
   * con dos ojos y sonrisa. Sus colores son los del material, no los del planificador.
   */
  function tinoMadera(id) {
    var k = 'pl-nogal-' + id + '-';
    var CABEZA = 'M32 6a20 20 0 1 1-20 20V6z', GOTA = 'M12 4a8 8 0 1 1-8 8V4z', OSCURO = '#2C190F';
    var CUERPO = '<rect x="20.5" y="41" width="23" height="22" rx="8.5"';
    var filo = ' stroke="' + OSCURO + '" stroke-width="1.5"';
    function de(n) { return 'url(#' + k + n + ')'; }
    /** Degradado: cada tono es [posición, color, opacidad]. */
    function tono(tipo, n, forma, tonos) {
      return '<' + tipo + 'Gradient id="' + k + n + '" ' + forma + '>' + tonos.map(function (s) {
        return '<stop offset="' + s[0] + '" stop-color="' + s[1] + '"' + (s[2] === undefined ? '' : ' stop-opacity="' + s[2] + '"') + '/>';
      }).join('') + '</' + tipo + 'Gradient>';
    }
    function recorte(n, figura) { return '<clipPath id="' + k + n + '">' + figura + '</clipPath>'; }
    function linea(d, color, opacidad, ancho) {
      return '<path d="' + d + '" fill="none" stroke="' + color + '" stroke-opacity="' + opacidad + '" stroke-width="' + ancho + '" stroke-linecap="round"/>';
    }
    function pierna(x) {
      return '<rect x="' + x + '" y="61" width="6.5" height="13" rx="3.2" fill="' + de('metal') + '"' + filo + '/>' +
        '<path d="M' + (x + 0.75) + ' 68.4h5v2.4a2.5 2.5 0 0 1-5 0z" fill="#1B130D"/>' + linea('M' + (x + 1.7) + ' 68.6h2.4', '#CDB79F', 0.7, 0.7);
    }
    function brazo(x) {
      return '<rect x="' + x + '" y="44" width="6" height="16" rx="3" fill="' + de('metal') + '"' + filo + '/>' +
        '<path d="M' + (x + 0.6) + ' 50.4h4.8" stroke="#17100B"/>' + linea('M' + (x + 1.9) + ' 46.4v2.4M' + (x + 1.9) + ' 52.4v3.4', '#E9D7C2', 0.75, 0.9);
    }
    function luz(x) { return '<circle cx="' + x + '" cy="23.6" r="6.6" fill="' + de('luz') + '"/>'; }
    function ojo(x) {
      return '<ellipse cx="' + x + '" cy="23.6" rx="2.9" ry="3.3" fill="' + de('ojo') + '"/><circle cx="' + (x + 1) + '" cy="22.5" r=".95" fill="#F4FCFF"/>';
    }
    var enDiagonal = 'x1="0" x2="1" y1="0" y2="1"';
    return '<svg viewBox="-6 -4 76 84" focusable="false" aria-hidden="true"><defs>' +
      '<filter id="' + k + 'halo" x="-20%" y="-20%" width="140%" height="140%">' +
      '<feMorphology in="SourceAlpha" operator="dilate" radius="1.6" result="borde"/>' +
      '<feFlood flood-color="#F6F2EA"/><feComposite in2="borde" operator="in" result="halo"/>' +
      '<feMerge><feMergeNode in="halo"/><feMergeNode in="SourceGraphic"/></feMerge></filter>' +
      tono('radial', 'nogal', 'gradientUnits="userSpaceOnUse" cx="21" cy="16" r="36"', [[0, '#B98A6B'], [0.3, '#8A5C41'], [0.66, '#623E29'], [1, '#442918']]) +
      tono('linear', 'duela', '', [[0, '#A87A5D'], [0.3, '#7F4E31'], [0.7, '#673B1E'], [1, '#46270F']]) +
      tono('linear', 'crema', enDiagonal, [[0, '#F3DCC5'], [0.5, '#DDBD9F'], [1, '#A98462']]) +
      tono('linear', 'aro', enDiagonal, [[0, '#C79A7D'], [0.45, '#7A4F38'], [1, '#4C2E1E']]) +
      tono('linear', 'metal', '', [[0, '#836E5A'], [0.45, '#4A392B'], [1, '#241A12']]) +
      tono('linear', 'cobre', enDiagonal, [[0, '#F0C9AF'], [1, '#C08E72']]) +
      tono('radial', 'ojo', 'cx=".42" cy=".38" r=".7"', [[0, '#DDF3FD'], [0.5, '#9BD3EC'], [1, '#5FAFD2']]) +
      tono('radial', 'luz', '', [[0, '#49B4E0', 0.55], [1, '#49B4E0', 0]]) +
      recorte('cabeza', '<path d="' + CABEZA + '"/>') + recorte('cuerpo', CUERPO + '/>') +
      recorte('pantalla', '<rect x="18" y="15" width="28" height="20" rx="7"/>') + '</defs>' +
      '<g filter="' + de('halo') + '"><g class="t-bob">' + pierna(24) + pierna(33.5) +
      '<g class="t-arm t-arm-l">' + brazo(15) + '</g>' +
      '<g class="t-arm t-arm-r"><g class="t-wave">' + brazo(43) + '</g></g>' +
      // Cuerpo: duelas, base crema, la sombra que le hace la cabeza y la gota en relieve.
      CUERPO + ' fill="' + de('duela') + '"/><g clip-path="' + de('cuerpo') + '">' +
      linea('M26.6 41q-1.7 11 .3 22M37.4 41q1.7 11-.3 22', OSCURO, 0.75, 0.8) + linea('M27.6 41q-1.6 11 .3 22M38.5 41q1.6 11-.3 22', '#D9AE90', 0.4, 0.5) +
      linea('M23.6 44q-.8 6 .1 11M41 45q.7 5 0 9', '#3A1F0F', 0.4, 0.5) +
      '<path d="M19 48.6q1.6 9.3 13 9.3t13-9.3V65H19z" fill="' + de('crema') + '" stroke="' + OSCURO + '" stroke-width=".9"/>' +
      linea('M22.2 55.4q2 3.6 6 4.7', '#FFF6EC', 0.75, 0.9) +
      '<ellipse cx="32" cy="43.6" rx="13" ry="4.6" fill="#1C0F08" fill-opacity=".45"/></g>' + CUERPO + ' fill="none"' + filo + '/>' +
      '<g transform="translate(26.5 46.1) scale(.46)"><path d="' + GOTA + '" transform="translate(1 1.4)" fill="' + OSCURO + '" fill-opacity=".7"/>' +
      '<path d="' + GOTA + '" fill="' + de('cobre') + '" stroke="#4A2A18" stroke-width="1.2"/></g>' +
      // Cabeza: vetas y brillo, el aro y la pantalla.
      '<g class="t-head"><path d="' + CABEZA + '" fill="' + de('nogal') + '"/><g clip-path="' + de('cabeza') + '">' +
      linea('M14 9q12 0 24-1M13 12.5q13-3 30-1M13.4 27q-.6 10 6 16M15.5 24q-1.5 12 9 20M49 17q3 9-1 17M46.5 38q-6 6-15 6.5M44 41.5q-6 4-13 4', '#2F1A0E', 0.38, 0.6) +
      linea('M14 10.4q12-.4 26-.6M14.5 26q-1 11 7.5 17.5M47.8 18q2.6 8-.8 15.5M44 39.7q-6 4-12 4.2', '#E3B797', 0.32, 0.55) +
      linea('M13.5 24V8', '#FFF1E2', 0.6, 1) + linea('M50 34a19 19 0 0 1-15 11', '#E8BD9D', 0.45, 1) +
      '<ellipse cx="17.5" cy="11.3" rx="3" ry="1.5" transform="rotate(-32 17.5 11.3)" fill="#FFF3E6" fill-opacity=".5"/></g>' +
      '<path d="' + CABEZA + '" fill="none"' + filo + ' stroke-linejoin="round"/>' +
      '<rect x="16.3" y="13.3" width="31.4" height="23.4" rx="8.6" fill="' + de('aro') + '" stroke="' + OSCURO + '" stroke-width=".7"/>' +
      '<rect x="18" y="15" width="28" height="20" rx="7" fill="#101417"/><g clip-path="' + de('pantalla') + '">' +
      '<path d="M18 15h13l-7 20h-6z" fill="#fff" fill-opacity=".045"/>' + luz(26.8) + luz(37.6) +
      '<g class="t-eye t-fb t-blink">' + ojo(26.8) + ojo(37.6) + '</g>' + linea('M29.1 29.3q3.1 2.9 6.2 0', '#8FD0EA', 1, 1.5) + '</g>' +
      '<rect x="20.8" y="17.3" width="5.2" height="1.7" rx=".85" fill="#fff" fill-opacity=".32"/>' +
      '</g></g></g></svg>';
  }

  // ── red ─────────────────────────────────────────────────────────────────
  function pedir(metodo, ruta, cuerpo) {
    var opciones = { method: metodo };
    if (cuerpo !== undefined) {
      // text/plain evita el preflight de CORS; el servidor lo lee como JSON.
      opciones.headers = { 'Content-Type': 'text/plain;charset=UTF-8' };
      opciones.body = JSON.stringify(cuerpo);
    }
    return fetch(BASE + '/' + KEY + ruta, opciones).then(function (r) {
      return r.json().catch(function () { return {}; }).then(function (d) {
        return { ok: r.ok, status: r.status, data: d || {}, retry: Number(r.headers.get('Retry-After')) || null };
      });
    }, function () {
      return { ok: false, status: 0, data: { message: navigator.onLine === false ? T.offline : T.error } };
    });
  }
  function ruta(resto) { return '/sessions/' + encodeURIComponent(local.session) + (resto || ''); }

  /** Mensaje de error para el visitante: el del servidor, o uno genérico. */
  function motivo(res) {
    if (res.status === 429 && res.retry) return f(T.wait, { n: res.retry });
    return (res.data && res.data.message) || T.error;
  }

  // ── estilos ─────────────────────────────────────────────────────────────
  // Y el mismo avión de papel para enviar.
  var SEND = '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M3 20.5 21 12 3 3.5 3 10l12 2-12 2z"/></svg>';
  // Los íconos de las formas de planificar y del paso de la imagen.
  var LINEA = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">';
  var ICONOS = {
    search: LINEA + '<circle cx="11" cy="11" r="6.5"/><path d="m20 20-4.2-4.2"/></svg>',
    catalog: LINEA + '<rect x="3" y="3" width="7.5" height="7.5" rx="1.8"/><rect x="13.5" y="3" width="7.5" height="7.5" rx="1.8"/><rect x="3" y="13.5" width="7.5" height="7.5" rx="1.8"/><rect x="13.5" y="13.5" width="7.5" height="7.5" rx="1.8"/></svg>',
    chat: LINEA + '<path d="M20.5 11.6a8.4 8.4 0 0 1-12.2 7.5L3.5 20.5l1.4-4.6a8.4 8.4 0 1 1 15.6-4.3z"/><path d="M8.4 11.7h.01M12 11.7h.01M15.6 11.7h.01" stroke-width="2.6"/></svg>',
    image: LINEA + '<rect x="3" y="4" width="18" height="16" rx="2.6"/><circle cx="9" cy="10" r="1.8"/><path d="m21 15.5-4.6-4.6L7.5 20"/></svg>',
    upload: LINEA + '<path d="M12 15.5V4"/><path d="m7.5 8.5 4.5-4.5 4.5 4.5"/><path d="M4 15.5v3.2A1.3 1.3 0 0 0 5.3 20h13.4a1.3 1.3 0 0 0 1.3-1.3v-3.2"/></svg>',
    check: LINEA + '<path d="m5 12.5 4.5 4.5L19 7.5"/></svg>',
    reiniciar: LINEA + '<path d="M3.5 12a8.5 8.5 0 1 0 2.6-6.1"/><path d="M3.5 4v5h5"/></svg>',
    lapiz: LINEA + '<path d="M4 20l1-4.2L15.6 5.2a2 2 0 0 1 2.8 0l.4.4a2 2 0 0 1 0 2.8L8.2 19 4 20z"/><path d="m13.8 7 3.2 3.2"/></svg>',
    ojo: LINEA + '<path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z"/><circle cx="12" cy="12" r="2.8"/></svg>',
    ojoNo: LINEA + '<path d="M3 3l18 18"/><path d="M10.6 5.6c.5-.1.9-.1 1.4-.1 6 0 9.5 6.5 9.5 6.5a17 17 0 0 1-3.1 3.9M6.4 7.4A16.6 16.6 0 0 0 2.5 12S6 18.5 12 18.5c1.5 0 2.9-.4 4.1-1"/><path d="M9.9 9.9a2.8 2.8 0 0 0 4.2 4.2"/></svg>',
    deshacer: LINEA + '<path d="M9 6.5 4.5 11 9 15.5"/><path d="M5 11h9.5a5 5 0 0 1 0 10H12"/></svg>',
    basura: LINEA + '<path d="M4.5 7h15"/><path d="M9.5 7V4.8h5V7"/><path d="m6.5 7 .9 12.2a1.3 1.3 0 0 0 1.3 1.3h6.6a1.3 1.3 0 0 0 1.3-1.3L17.5 7"/></svg>',
  };
  // Fondo del render vacío: un patrón de íconos de línea (Tino, pérgola, lámpara, regla, planta,
  // sofá, lápiz, casa, martillo) que se usa como máscara: toma el color del planificador, muy tenue.
  var PATRON = '<svg xmlns="http://www.w3.org/2000/svg" width="280" height="280" viewBox="0 0 280 280" fill="none" stroke="#000" stroke-linecap="round" stroke-linejoin="round"><g transform="translate(22 14) scale(1.1)" stroke-width="1.4"><path d="M16 3a10 10 0 1 1-10 10V3z"/><rect x="9.5" y="8" width="13" height="9.5" rx="3.5"/><circle cx="16.8" cy="12.7" r="1.7"/><rect x="10.5" y="24.5" width="11" height="10.5" rx="4"/><rect x="7" y="26" width="3" height="7.5" rx="1.5"/><rect x="22" y="19.5" width="3" height="7.5" rx="1.5" transform="rotate(25 23.5 27)"/><path d="M13.5 35.5v4.5M18.5 35.5v4.5"/></g><g transform="translate(116 22) scale(1.5)" stroke-width="1"><path d="M3 9l4-4h14l-4 4zM6.5 9l4-4M10 9l4-4M13.5 9l4-4M4 9v12M16 9v12M20.5 5.5V18"/></g><g transform="translate(214 4) scale(1.5)" stroke-width="1"><path d="M12 1v6M5 14a7 7 0 0 1 14 0zM10 14a2 2 0 0 0 4 0M12 19v2M7.6 17.6l-1.3 1.3M16.4 17.6l1.3 1.3"/></g><g transform="translate(48 104) rotate(-28 18 18) scale(1.5)" stroke-width="1"><rect x="2" y="8.5" width="20" height="7" rx="1.5"/><path d="M6 8.5v2.5M10 8.5v3.5M14 8.5v2.5M18 8.5v3.5"/></g><g transform="translate(148 100) scale(1.5)" stroke-width="1"><path d="M7.5 15h9l-1.2 7H8.7zM12 15V8.5M12 11.5C9 11.5 7 9.5 7 6.5c3 0 5 2 5 5zM12 9.5c0-3 2-5 5-5 0 3-2 5-5 5z"/></g><g transform="translate(226 110) scale(1.45)" stroke-width="1.03"><path d="M5 11.5V8.5a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v3M3 12.5a2 2 0 0 1 4 0V15h10v-2.5a2 2 0 0 1 4 0V18a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1zM5.5 19v2M18.5 19v2"/></g><g transform="translate(16 196) scale(1.45)" stroke-width="1.03"><path d="M15 4.5l4.5 4.5L9 19.5H4.5V15zM12.8 6.7l4.5 4.5"/></g><g transform="translate(106 194) scale(1.5)" stroke-width="1"><path d="M3 11l9-7 9 7M5.5 9.2V20h13V9.2M10 20v-5h4v5"/></g><g transform="translate(206 196) rotate(-38 18 18) scale(1.5)" stroke-width="1"><rect x="5" y="4" width="14" height="4.8" rx="1.2"/><rect x="10.8" y="8.8" width="2.4" height="12.2" rx="1.2"/></g><g stroke-width="1.3"><path d="M92 76v8M88 80h8"/><path d="M196 64v8M192 68h8"/><path d="M130 164v8M126 168h8"/><path d="M260 170v8M256 174h8"/><path d="M72 252v8M68 256h8"/></g><g fill="#000" stroke="none"><circle cx="24" cy="160" r="1.4"/><circle cx="180" cy="258" r="1.4"/><circle cx="262" cy="80" r="1.4"/><circle cx="104" cy="140" r="1.4"/></g></svg>';
  var FONDO = 'url("data:image/svg+xml,' + encodeURIComponent(PATRON) + '") 0 0/280px 280px repeat';

  var CSS = [
    // Se aísla de los estilos del sitio salvo la tipografía, para que el bloque se vea de la página.
    ':host{all:initial;display:block;font-family:inherit}',
    '.pl{--bg:#fbf9f6;--soft:#f4efe8;--line:#e6ded3;--ink:#1f1b17;--muted:#70675d;--ok:#2e7d4f;--ok-bg:#e3f2e8;--warn:#9a6200;--warn-bg:#fff1d6;',
    '--bad:#b3261e;--bad-bg:#fce4e2;--grey:#70675d;--grey-bg:#ece7e0;container-type:inline-size;font-family:var(--pl-font,inherit);',
    'color:var(--ink);background:var(--bg);border:1px solid var(--line);border-radius:24px;overflow:hidden;box-sizing:border-box;',
    'line-height:1.45;font-size:15px;-webkit-font-smoothing:antialiased;text-align:left;position:relative}',
    // Confirmación propia (no la del navegador): una tarjeta sobre el planificador, cerca de arriba.
    '.dlg{position:absolute;inset:0;z-index:30;background:rgba(31,27,23,.38);display:flex;align-items:flex-start;justify-content:center;padding:96px 16px 16px}',
    '.dlg-card{width:100%;max-width:420px;background:#fff;border-radius:18px;padding:24px;box-shadow:0 18px 48px rgba(31,27,23,.25);display:flex;flex-direction:column;gap:10px;text-align:center;align-items:center}',
    '.dlg-card .ic{width:52px;height:52px;border-radius:50%}.dlg-card .ic svg{width:26px;height:26px}',
    '.dlg-card b{font-size:18px;line-height:1.3}.dlg-card p{margin:0;color:var(--muted);font-size:14px}',
    '.dlg-btns{display:flex;gap:10px;margin-top:8px;width:100%}.dlg-btns>*{flex:1;padding:10px 16px;font-size:14px;white-space:nowrap}',
    '.ghost:hover:not(:disabled){background:var(--c-soft)}',
    '.pl *,.pl *::before,.pl *::after{box-sizing:border-box}',
    '.pl button{font:inherit;cursor:pointer}.pl button:disabled{cursor:default;opacity:.55}',
    '.pl [hidden]{display:none!important}',
    '.head{display:flex;gap:12px;align-items:center;justify-content:space-between;flex-wrap:wrap;padding:16px 28px;border-bottom:1px solid var(--line)}',
    // A la derecha de la barra: cuánto quiere invertir (editable) y «Empezar de nuevo».
    '.hright{display:flex;align-items:center;gap:16px;flex-wrap:wrap}',
    '.head h2{margin:0;font-size:20px;font-weight:700;letter-spacing:-.01em}',
    // «Empezar de nuevo»: botón de contorno discreto con su ícono; toma el color de marca al pasar.
    '.reset{display:inline-flex;align-items:center;gap:6px;border:1px solid var(--line);background:#fff;color:var(--muted);border-radius:999px;padding:7px 14px;font-size:13px;font-weight:600;line-height:1;transition:border-color .15s,color .15s,background .15s}',
    '.reset svg{width:15px;height:15px;flex:none}',
    '.reset:hover:not(:disabled),.reset:focus-visible{border-color:var(--c);color:var(--c);background:var(--c-soft);outline:0}',
    '@media (prefers-reduced-motion:reduce){.reset{transition:none}}',
    // Alto fijo: el bloque no cambia de tamaño con cada mensaje; cada columna hace scroll por dentro.
    '.body{display:grid;grid-template-columns:minmax(210px,.8fr) minmax(0,2.8fr);height:690px}',
    '.body.sin-izq{grid-template-columns:minmax(0,1fr)}',
    '.left>.sec:first-child{margin-top:0}',
    '.col{padding:24px;min-width:0;min-height:0}.left{border-right:1px solid var(--line);padding:20px 18px}',
    // La columna del catálogo es una pila: el título y los chips arriba, y la lista de productos llena el resto.
    '.left{overflow-y:auto;overscroll-behavior:contain;scrollbar-width:thin;display:flex;flex-direction:column}',
    '.cat{display:flex;flex-direction:column;flex:1 1 auto;min-height:0}.cat .tipos{flex:1 1 auto;min-height:0}',
    '.lbl{display:block;margin:0 0 8px;color:var(--c);font-size:12px;font-weight:700;letter-spacing:.08em;text-transform:uppercase}',
    '.money{display:flex;align-items:center;gap:8px;border:2px solid var(--c);border-radius:14px;padding:8px 16px;background:#fff}',
    '.money span{color:var(--c);font-weight:700;font-size:20px}',
    '.money input{flex:1;min-width:0;border:0;outline:0;background:transparent;font:inherit;font-size:30px;font-weight:700;color:var(--ink);padding:4px 0}',
    '.hint{color:var(--muted);font-size:13px;margin:6px 0 0}',
    '.sec{margin-top:24px}',
    '.chips{display:flex;flex-wrap:wrap;gap:8px}',
    '.chip{border:1px solid var(--line);background:#fff;color:var(--ink);border-radius:10px;padding:8px 14px;font-size:14px}',
    '.chip:hover:not(:disabled){border-color:var(--c)}',
    '.chip.on{background:var(--c);border-color:var(--c);color:var(--on)}',
    '.tipos{display:flex;flex-direction:column;gap:10px}',
    // El buscador de arriba del catálogo: busca en todas las categorías mientras escribe.
    '.busca{display:flex;align-items:center;gap:8px;flex:none;margin:0 0 10px;padding:0 12px;height:38px;border:1px solid var(--line);border-radius:999px;',
    'background:#fff;color:var(--muted);cursor:text;transition:border-color .2s ease,box-shadow .2s ease}',
    '.busca:focus-within{border-color:var(--c);box-shadow:0 0 0 3px var(--c-soft)}',
    '.busca svg{width:16px;height:16px;flex:none}',
    '.busca input{flex:1 1 auto;min-width:0;border:0;outline:0;background:transparent;font:inherit;font-size:14px;color:var(--ink);padding:0}',
    '.busca input::placeholder{color:var(--muted)}.cajon .busca{margin:0}',
    // En el catálogo, chips compactos: muchas categorías caben sin ocupar medio panel.
    '.tipos .chips{gap:6px}.tipos .chip{padding:5px 10px;font-size:12.5px;border-radius:8px;line-height:1.3}',
    // La lista de productos de la categoría: foto, nombre y precio de referencia.
    '.prods{display:flex;flex-direction:column;gap:6px;flex:1 1 auto;min-height:160px;overflow-y:auto;overscroll-behavior:contain;scrollbar-width:thin;padding-right:2px}',
    '.prod{display:flex;gap:10px;align-items:center;width:100%;text-align:left;border:1px solid var(--line);background:#fff;border-radius:12px;padding:6px;color:var(--ink)}',
    '.prod:hover:not(:disabled){border-color:var(--c)}.prod.on{border:2px solid var(--c);padding:5px}',
    '.prod img,.prod .ph{width:52px;height:52px;border-radius:9px;object-fit:cover;flex:none;background:linear-gradient(135deg,#dfe7ee,#efe6d8)}',
    '.prod .pt{min-width:0;display:flex;flex-direction:column;gap:2px}',
    '.prod b{font-size:14px;line-height:1.25;overflow-wrap:anywhere}.prod small{color:var(--muted);font-size:12px}',
    // El catálogo en el chat (con chat o desde una imagen). En pantallas amplias, un cajón que
    // entra por la izquierda sobre el escenario: el chat no se mueve mientras escribe.
    '.body{position:relative}',
    '.cajon{position:absolute;z-index:6;top:0;bottom:0;left:0;width:320px;max-width:44%;background:var(--bg);border-right:1px solid var(--line);',
    'box-shadow:14px 0 34px rgba(31,27,23,.14);padding:18px 16px;display:flex;flex-direction:column;gap:12px;',
    'transform:translateX(-104%);visibility:hidden;transition:transform .26s ease,visibility 0s linear .26s}',
    '.cajon.on{transform:none;visibility:visible;transition:transform .26s ease}',
    '.cajon .prods{flex:1 1 auto;min-height:0}',
    // Sin renders el chat ocupa el centro: se corre para dejarle lugar al cajón.
    '.center:not(.con-render)>.chat{transition:margin-left .26s ease}',
    '.body.con-cajon>.center:not(.con-render)>.chat{margin-left:304px}',
    // Con render, la píldora de precio va sobre él, arriba a la izquierda: se corre con el cajón para que no la tape
    // (320px del cajón menos los 24px de margen de la columna, más su separación de 14px).
    '.render .pildora{transition:left .26s ease,max-width .26s ease}',
    '.body.con-cajon .render .pildora{left:310px;max-width:calc(100% - 376px)}',
    // La pestaña para sacar el catálogo a mano: asoma por el borde izquierdo cuando el cursor se acerca.
    '.asa{position:absolute;z-index:5;left:0;top:50%;width:28px;height:40px;margin-top:-20px;padding:0 3px 0 0;border:1px solid var(--line);border-left:0;',
    'border-radius:0 999px 999px 0;background:#fff;color:var(--c);display:flex;align-items:center;justify-content:center;cursor:pointer;',
    'box-shadow:3px 2px 10px rgba(31,27,23,.10);opacity:.9;pointer-events:auto;',
    'transition:transform .3s cubic-bezier(.2,.8,.2,1),opacity .22s ease,width .2s ease,background-color .2s ease}',
    '.asa svg{width:15px;height:15px}.asa[hidden]{display:none}',
    '.asa.asoma,.asa:focus-visible{opacity:1;pointer-events:auto;transform:none;outline:0}',
    '.asa:hover,.asa:focus-visible{width:34px;background:var(--c-soft)}',
    // Siempre a la vista con el catálogo cerrado (sin cursor no habría cómo descubrirla); al acercarse, se destaca.
    '.asa.asoma{opacity:1}',
    '@media (prefers-reduced-motion:reduce){.cajon,.cajon.on,.center:not(.con-render)>.chat,.asa,.render .pildora{transition:none}}',
    '.vcab{display:flex;align-items:center;gap:8px;min-width:0}.vcab .lbl{margin:0;flex:none}',
    '.vq{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:var(--muted);font-size:13px}',
    '.vcab .link{font-size:13px;white-space:nowrap}',
    '.vcab .x{margin-left:auto;flex:none;width:32px;height:32px;border:0;border-radius:999px;background:transparent;color:var(--muted);font-size:20px;line-height:1;padding:0}',
    '.vcab .x:hover,.vcab .x:focus-visible{background:var(--c-soft);color:var(--ink);outline:0}',
    '.vtipos{display:flex;flex-direction:column;gap:10px;flex:1 1 auto;min-height:0}',
    '.vtipos .chips{gap:6px}.vtipos .chip{padding:5px 10px;font-size:12.5px;border-radius:8px;line-height:1.3}',
    // En el teléfono va dentro del chat, encima de donde se escribe (ver @container abajo).
    '.tira{display:none}',
    '.medir{display:flex;flex-wrap:wrap;align-items:flex-end;gap:10px;background:var(--soft);border-radius:14px;padding:12px 14px}',
    '.medir .lbl{width:100%;margin:0}.medir label{display:flex;flex-direction:column;gap:4px;font-size:12px;color:var(--muted)}',
    '.medir input{width:96px;border:1px solid var(--line);border-radius:10px;padding:8px 10px;font:inherit;color:var(--ink);background:#fff;outline:0}',
    '.medir input:focus{border-color:var(--c)}.medir .area{font-size:13px;color:var(--muted);padding-bottom:9px}',
    '.medir button{border:0;border-radius:999px;background:var(--c);color:var(--on);font-weight:700;padding:10px 18px;margin-left:auto}',
    '.center{display:flex;flex-direction:column;gap:12px;overflow:hidden}',
    '.center>*{flex:none}',
    // Con renders: el render ocupa todo el escenario y el chat flota encima, a la
    // derecha y abajo (≈60 % del alto), sin caja: como los comentarios de un live,
    // los mensajes van directo sobre el render y los de arriba se pierden en un degradado.
    '.center.con-render{display:block;position:relative}',
    '.center.con-render>.render{height:100%}',
    '.center.con-render>.chat{position:absolute;right:36px;bottom:36px;width:clamp(380px,46%,600px);height:60%;min-height:380px;background:transparent;border:0;border-radius:0;padding:0}',
    // Los mensajes anclados abajo, sin barra de scroll y con un degradado largo arriba.
    '.center.con-render .log{scrollbar-width:none}.center.con-render .log::-webkit-scrollbar{display:none}',
    '.center.con-render .log>:first-child{margin-top:auto}',
    '.center.con-render .log.fade{-webkit-mask-image:linear-gradient(to bottom,transparent 0,rgba(0,0,0,.35) 16%,#000 40%);mask-image:linear-gradient(to bottom,transparent 0,rgba(0,0,0,.35) 16%,#000 40%)}',
    '.center.con-render .msg,.center.con-render .dots,.center.con-render .alts>*,.center.con-render .ask,.center.con-render .tray.on{box-shadow:0 2px 10px rgba(31,27,23,.14)}',
    // El aviso del render vacío va en la parte que el chat deja libre (a su izquierda).
    '.center.con-render>.render.empty{padding-right:calc(clamp(380px,46%,600px) + 40px)}',
    // El chat en su caja: ocupa el resto del alto bajo el render; los mensajes hacen scroll por dentro.
    '.center>.chat{flex:1 1 auto;min-height:0;display:flex;flex-direction:column;gap:10px;background:var(--soft);border:1px solid var(--line);border-radius:16px;padding:12px}',
    '.chat>*{flex:none}.alts:empty{display:none}',
    '.log{display:flex;flex-direction:column;gap:10px;flex:1 1 auto;min-height:0;overflow-y:auto;overscroll-behavior:contain;scrollbar-width:thin;padding-right:2px}',
    // Con mensajes arriba (scroll), el borde superior se desvanece: aparecen y desaparecen al desplazarse.
    '.log.fade{-webkit-mask-image:linear-gradient(to bottom,transparent 0,#000 64px);mask-image:linear-gradient(to bottom,transparent 0,#000 64px)}',
    '.msg{max-width:88%;padding:12px 16px;border-radius:16px;white-space:pre-wrap;word-wrap:break-word}',
    '.msg.me{align-self:flex-end;background:var(--c);color:var(--on);border-bottom-right-radius:6px}',
    '.msg.bot{align-self:flex-start;background:#fff;border:1px solid var(--line);border-bottom-left-radius:6px}',
    '.msg.err{align-self:flex-start;background:var(--bad-bg);color:var(--bad);font-size:14px}',
    '.msg .replies{display:flex;flex-wrap:wrap;gap:8px;margin-top:12px}',
    '.reply{border:1.5px solid var(--c);background:#fff;color:var(--c);border-radius:999px;padding:7px 16px;font-weight:600;font-size:14px}',
    '.reply:hover:not(:disabled){background:var(--c);color:var(--on)}',
    // Tino: el encabezado del chat y los tres puntos mientras responde (mismas animaciones del chat web).
    // A la derecha del encabezado del chat: precio y medidas (chips) y el presupuesto, compacto.
    // Sin chat no está Tino: van a la izquierda, el presupuesto primero.
    '.presu{display:flex;align-items:center;gap:10px}',
    '.presu .lbl{margin:0;font-size:11px;letter-spacing:.07em}',
    '.presu .money{width:150px;gap:6px;border-width:1.5px;border-radius:10px;padding:2px 10px}',
    '.presu .money span{font-size:14px}.presu .money input{font-size:17px;padding:5px 0}',
    '.presu .money:focus-within{box-shadow:0 0 0 3px var(--c-soft)}',
    // Muy angosto (teléfono): no cabe al lado de Tino; va debajo, a todo el ancho.
    // Teléfono: el presupuesto en su propia fila, a todo el ancho.
    // Teléfono: el presupuesto en su propia fila a todo el ancho, «Empezar de nuevo» a la derecha
    // del campo y la píldora en dos líneas si no cabe.
    '@container (max-width:479px){.hright{width:100%}.presu{flex:1 1 auto;flex-direction:column;align-items:stretch;gap:4px}.presu .money{width:auto}',
    '.head h2{font-size:18px}.htit small{white-space:nowrap}.hright{flex-wrap:nowrap;align-items:flex-end;gap:10px}.presu{min-width:0}.reset{flex:none;padding:10px;margin-bottom:2px}.reset .rtxt{display:none}.reset svg{width:17px;height:17px}',
    '.render .pildora{border-radius:14px;align-items:flex-start}.render .pildora i{margin-top:4px}.render .pildora span{white-space:normal}}',
    // Tino, en la barra del planificador: su figura junto al título y, debajo, que responde en segundos.
    '.hleft{display:flex;align-items:center;gap:12px;min-width:0}.hleft .tino svg{width:46px;height:51px}',
    '.htit{display:flex;flex-direction:column;min-width:0}',
    '.htit small{display:flex;align-items:center;gap:6px;color:var(--muted);font-size:12px;margin-top:2px}',
    ".htit small::before{content:'';width:7px;height:7px;border-radius:50%;background:var(--ok)}",
    '.tino{line-height:0;flex:none}.tino svg{display:block;overflow:visible}',
    '.typing{align-self:flex-start;display:flex;align-items:flex-end;gap:8px}',
    '.typing .tino svg{width:46px;height:51px}',
    // La nubecita de lo que va pensando: el cuerpo, sus bultos y las dos burbujas que bajan hacia Tino.
    '.nube{position:relative;display:inline-block;padding:13px 20px;border-radius:26px;background:#fff;color:var(--ink);font-size:15px;font-weight:600;line-height:1.3;text-align:left;filter:drop-shadow(0 4px 12px rgba(31,27,23,.2))}',
    '.nube i{position:absolute;border-radius:50%;background:#fff}',
    '.nube i:nth-child(1){left:12%;top:-11px;width:36px;height:36px}.nube i:nth-child(2){left:36%;top:-18px;width:48px;height:48px}.nube i:nth-child(3){right:13%;top:-10px;width:34px;height:34px}',
    '.nube i:nth-child(4){right:24%;bottom:-8px;width:32px;height:32px}.nube i:nth-child(5){left:2px;bottom:-11px;width:14px;height:14px}.nube i:nth-child(6){left:-13px;bottom:-22px;width:8px;height:8px}',
    '.nube .nt{position:relative;display:block;transition:opacity .2s ease,transform .2s ease}.nube .nt.cambia{opacity:0;transform:translateY(5px)}',
    '.typing .nube{margin:14px 0 24px 8px;max-width:230px;font-size:14px}.typing .dots{display:none}',
    // Con render, Tino flota en grande sobre el escenario, en la parte que el chat deja libre; en el chat quedan los tres puntos.
    '.espera{position:absolute;z-index:3;left:0;right:calc(clamp(380px,46%,600px) + 36px);bottom:48px;display:flex;align-items:flex-end;justify-content:center;gap:16px;pointer-events:none;opacity:0;visibility:hidden;transition:opacity .3s ease,visibility 0s linear .3s}',
    '.espera.on{opacity:1;visibility:visible;transition:opacity .3s ease .15s}',
    '.espera .tino{animation:pl-flota 3.2s ease-in-out infinite}.espera .tino svg{width:112px;height:124px}',
    '.espera .nube{margin-bottom:92px;max-width:230px;animation:pl-flota 3.2s ease-in-out -.5s infinite}',
    '.body.con-cajon .espera{left:304px}',
    // Con el catálogo abierto queda una franja angosta: la nube va encima de Tino. Si ni así cabe, los dos suben a lo que el chat deja libre arriba.
    '@container (min-width:1000px) and (max-width:1299px){.body.con-cajon .espera{flex-direction:column-reverse;align-items:center;gap:0}.body.con-cajon .espera .nube{margin-bottom:26px;max-width:168px;padding:12px 16px;font-size:14px;text-align:center}',
    '.body.con-cajon .espera .nube i:nth-child(5){left:calc(50% - 10px);bottom:-13px}.body.con-cajon .espera .nube i:nth-child(6){left:calc(50% - 3px);bottom:-24px}}',
    '@container (min-width:820px) and (max-width:999px){.body.con-cajon .espera{right:14px;top:64px;bottom:auto}.body.con-cajon .espera .tino svg{width:88px;height:97px}.body.con-cajon .espera .nube{margin-bottom:62px}}',
    '@keyframes pl-flota{0%,100%{transform:translateY(0) rotate(-1deg)}50%{transform:translateY(-10px) rotate(1deg)}}',
    '@container (min-width:820px){.center.con-render .typing .tino,.center.con-render .typing .nube{display:none}.center.con-render .typing .dots{display:flex}}',
    // Angosto: el chat va debajo del escenario, así que al escribir Tino piensa ahí, donde está mirando; con el render, sobre el escenario.
    '@container (max-width:819px){.espera,.body.con-cajon .espera{left:16px;right:16px;top:20px;bottom:auto;height:246px;gap:12px}.espera.en-mensaje{display:none}.espera .tino svg{width:88px;height:97px}.espera .nube{margin-bottom:70px;max-width:190px;font-size:14px}}',
    '.dots{background:#fff;border:1px solid var(--line);border-radius:14px;border-bottom-left-radius:4px;padding:10px 12px;display:flex;gap:4px}',
    '.dots i{width:7px;height:7px;border-radius:50%;background:#b9aeb2;animation:pl-dot 1.2s infinite}',
    '.dots i:nth-child(2){animation-delay:.15s}.dots i:nth-child(3){animation-delay:.3s}',
    '@keyframes pl-dot{0%,60%,100%{transform:none;opacity:.5}30%{transform:translateY(-4px);opacity:1}}',
    '.t-fb{transform-box:fill-box;transform-origin:center}',
    '.t-blink{animation:t-blink 4s ease-in-out infinite}',
    '.t-bob{animation:t-bob 3.2s ease-in-out infinite}',
    '.t-head{transform-box:view-box;transform-origin:32px 42px}',
    '.t-arm{transform-box:view-box}.t-arm-l{transform-origin:18px 47px;transform:rotate(8deg)}.t-arm-r{transform-origin:46px 47px;transform:rotate(-8deg)}',
    '@keyframes t-blink{0%,92%,100%{transform:scaleY(1)}95%{transform:scaleY(.1)}}',
    '@keyframes t-bob{0%,100%{transform:translateY(0)}50%{transform:translateY(1.2px)}}',
    '@media (prefers-reduced-motion:reduce){.t-blink,.t-bob,.dots i,.espera .tino,.espera .nube{animation:none}.nube .nt,.espera,.espera.on{transition:none}}',
    // Un solo campo, como el chat web: clip, texto y enviar dentro del mismo borde.
    '.ask{display:flex;align-items:flex-end;gap:4px;border:1px solid var(--line);border-radius:14px;background:#fff;padding:4px}',
    '.ask:focus-within{border-color:var(--c)}',
    '.ask textarea{flex:1;min-width:0;resize:none;border:0;padding:10px 6px;font:inherit;color:var(--ink);background:transparent;min-height:40px;max-height:140px;outline:0}',
    '.ask textarea::placeholder{white-space:nowrap;overflow:hidden;text-overflow:ellipsis}',
    '.send{width:40px;height:40px;flex:none;border:0;border-radius:50%;background:var(--c);color:var(--on);display:grid;place-items:center;padding:0}',
    '.send:disabled{opacity:.45;cursor:default}.send svg{width:18px;height:18px}',
    '.send:focus-visible{outline:2px solid var(--c);outline-offset:2px}',
    '.clip{width:40px;height:40px;flex:none;border:0;border-radius:10px;background:transparent;color:var(--muted);display:grid;place-items:center;padding:0}',
    '.clip:hover:not(:disabled){color:var(--c)}.clip:disabled{opacity:.45;cursor:default}.clip svg{width:22px;height:22px}',
    '.clip:focus-visible{outline:2px solid var(--c);outline-offset:2px}',
    '.tray{display:none}.tray.on{display:flex;gap:12px;align-items:center;border:1px solid var(--line);border-radius:12px;padding:8px 10px;background:#fff}',
    '.tray img{width:48px;height:48px;border-radius:8px;object-fit:cover;flex:none}',
    '.tray b{display:block;font-size:14px}.tray small{color:var(--muted);font-size:13px}',
    '.tray .x{margin-left:auto;background:none;border:0;color:var(--muted);font-size:18px;padding:4px 6px}',
    '.tray .ver{display:flex;gap:12px;align-items:center;flex:1;min-width:0;background:none;border:0;padding:0;color:inherit;text-align:left;cursor:zoom-in}',
    '.tray .ver:hover b{color:var(--c)}.photo img.ver{cursor:zoom-in}',
    '.alts{display:flex;flex-wrap:wrap;gap:8px}',
    '.chip.sug{border-color:#d6b866;background:#fff8e6;color:#5b4512}.chip.sug:hover:not(:disabled){border-color:#b8953c}',
    '.first{align-self:flex-start;border:0;border-radius:999px;background:var(--c);color:var(--on);font-weight:700;padding:12px 22px}',
    '.empty{color:var(--muted);font-size:14px;border:1px dashed var(--line);border-radius:14px;padding:20px;text-align:center}',
    // El pie, en una línea delgada: la nota y los renders a la izquierda; el contacto y la firma a la derecha.
    '.foot{display:flex;gap:8px 16px;align-items:center;justify-content:space-between;flex-wrap:wrap;padding:8px 28px;border-top:1px solid var(--line);background:var(--soft)}',
    '.foot.solo-firma{justify-content:center}',
    '.fizq{display:flex;flex-wrap:wrap;align-items:baseline;gap:0 6px;min-width:0}',
    ".fnote,.foot .kept{color:var(--muted);font-size:12px}.fnote::after{content:'·';margin-left:6px}",
    '.fder{display:flex;align-items:center;gap:16px;margin-left:auto}.foot.solo-firma .fder{margin-left:0}',
    '.foot .primary{padding:8px 18px;font-size:14px}',
    // La misma firma que el chat web (widget.js), pegada al pie.
    '.powered{font-size:11px;color:var(--muted);white-space:nowrap}',
    '.powered a{color:inherit;text-decoration:none}.powered a:hover{color:var(--ink);text-decoration:underline}',
    '.btns{display:flex;gap:10px;flex-wrap:wrap}',
    '.ghost{border:1.5px solid var(--c);background:#fff;color:var(--c);border-radius:999px;padding:11px 22px;font-weight:700}',
    '.primary{border:0;background:var(--c);color:var(--on);border-radius:999px;padding:12px 24px;font-weight:700;text-decoration:none;display:inline-block;text-align:center}',
    '.primary:hover{filter:brightness(1.06)}',
    '.sr{position:absolute;width:1px;height:1px;overflow:hidden;clip:rect(0 0 0 0);white-space:nowrap}',
    '.photo{display:flex;gap:12px;align-items:center;width:100%;border:1.5px dashed var(--line);border-radius:14px;padding:12px;background:transparent;color:var(--ink);text-align:left}',
    '.photo:hover:not(:disabled){border-color:var(--c)}',
    '.photo img,.photo .ph{width:56px;height:56px;border-radius:10px;object-fit:cover;flex:none;background:linear-gradient(135deg,#dfe7ee,#efe6d8)}',
    '.photo b{display:block;font-size:14px}.photo small{color:var(--muted);font-size:13px}',
    '.photo .x{margin-left:auto;background:none;border:0;color:var(--muted);font-size:18px;padding:4px}',
    // Siempre arriba y de alto fijo, haya render o no: el chat queda debajo sin saltos.
    '.render{position:relative;border-radius:16px;overflow:hidden;background:var(--soft);height:220px;display:flex;align-items:center;justify-content:center;text-align:center}',
    '.render.empty{border:1.5px dashed var(--line);background:#f6f1ea;padding:16px}',
    '.render.empty b{display:block;font-size:16px;margin-bottom:4px}.render.empty span{color:var(--muted);font-size:13px}',
    // El patrón detrás, y un halo del color del fondo para que el texto se lea limpio encima.
    ".render.empty::before{content:'';position:absolute;inset:0;pointer-events:none;background:var(--c);opacity:.1;-webkit-mask:" + FONDO + ';mask:' + FONDO + '}',
    '.render .vacio{position:relative;padding:28px 44px;background:radial-gradient(closest-side,#f6f1ea 62%,rgba(246,241,234,0))}',
    '.render img{width:100%;height:100%;object-fit:cover;display:block}',
    // Precio y medidas de lo que está en pantalla, en una sola píldora (el punto es el semáforo).
    '.pildora{position:absolute;top:14px;left:14px;z-index:1;max-width:calc(100% - 80px);text-align:left;background:#fff;border-radius:999px;padding:6px 14px;font-size:13px;font-weight:700;color:var(--ink);display:flex;gap:8px;align-items:center;box-shadow:0 2px 8px rgba(0,0,0,.12)}',
    '.pildora span{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}',
    '.pildora i{width:9px;height:9px;border-radius:50%;flex:none;background:var(--grey)}',
    '.pildora i.fits{background:var(--ok)}.pildora i.tight{background:#d99a1e}.pildora i.over{background:var(--bad)}',
    // Sin renders (no hay escenario): arriba del chat.
    '.chat>.pildora{position:static;align-self:flex-start;max-width:100%;box-shadow:none;border:1px solid var(--line)}',
    '.render.zoomable img{cursor:zoom-in}',
    '.render .expand{position:absolute;top:14px;right:14px;width:38px;height:38px;border:0;border-radius:999px;background:rgba(31,27,23,.72);color:#fff;font-size:18px;line-height:1;display:flex;align-items:center;justify-content:center;box-shadow:0 2px 8px rgba(0,0,0,.2)}',
    '.render .expand:hover{background:rgba(31,27,23,.9)}.render .expand:focus-visible{outline:2px solid #fff;outline-offset:2px}',
    // El lápiz para marcar cambios (y el ojo para mostrar u ocultar las marcas), junto a ⤢.
    '.render .lapiz,.render .ojo{position:absolute;top:14px;width:38px;height:38px;border:0;border-radius:999px;background:rgba(31,27,23,.72);color:#fff;display:flex;align-items:center;justify-content:center;box-shadow:0 2px 8px rgba(0,0,0,.2);padding:0}',
    '.render .lapiz{right:60px}.render .ojo{right:106px}.render .lapiz svg,.render .ojo svg{width:18px;height:18px}',
    '.render .lapiz:hover,.render .ojo:hover{background:rgba(31,27,23,.9)}.render .lapiz:focus-visible,.render .ojo:focus-visible{outline:2px solid #fff;outline-offset:2px}',
    '.render.con-lapiz .pildora{max-width:calc(100% - 126px)}.render.con-ojo .pildora{max-width:calc(100% - 172px)}',
    '.render svg.marcas{position:absolute;inset:0;width:100%;height:100%;pointer-events:none}',
    // Angosto, el chat va debajo del render: el lápiz y el ojo bajan a la esquina libre y la píldora conserva su ancho.
    '@container (max-width:819px){.render .lapiz,.render .ojo{top:auto;bottom:14px}.render .lapiz{right:14px}.render .ojo{right:60px}',
    '.render.con-lapiz .pildora,.render.con-ojo .pildora{max-width:calc(100% - 80px)}}',
    // Abajo a la izquierda: abajo a la derecha lo tapa el chat.
    '.render .tag{position:absolute;left:14px;bottom:14px;background:rgba(31,27,23,.82);color:#fff;border-radius:8px;padding:5px 10px;font-size:12px}',
    '.render .tag.arriba{top:14px;bottom:auto}.render.con-pildora .tag.arriba{top:52px}',
    // Sus imágenes no se seleccionan ni se arrastran (ver dragstart en montar).
    '.pl img{-webkit-user-select:none;user-select:none;-webkit-user-drag:none}',
    // Arrastrando una imagen: el escenario se vuelve la zona donde soltarla (por encima del chat).
    '.capa{position:absolute;inset:12px;z-index:4;display:none;flex-direction:column;align-items:center;justify-content:center;gap:8px;text-align:center;',
    'border:2px dashed var(--c);border-radius:14px;background:rgba(255,255,255,.9);color:var(--ink);pointer-events:none}',
    '.capa .ic{width:56px;height:56px;border-radius:50%}.capa .ic svg{width:28px;height:28px}',
    '.capa b{font-size:18px}.capa span{color:var(--muted);font-size:14px}',
    '.center.arrastrando>.render{z-index:5}.center.arrastrando .capa{display:flex}',
    // Sobre la imagen de la que sale el render: su aviso de espera o de fallo, arriba al centro.
    '.rwait{position:absolute;left:50%;top:28%;transform:translateX(-50%);background:rgba(255,255,255,.94);border-radius:14px;padding:14px 18px;box-shadow:0 4px 14px rgba(31,27,23,.14);max-width:80%}',
    '.rwait b{display:block;font-size:15px}.rwait span{color:var(--muted);font-size:13px}',
    '.spin{width:26px;height:26px;border:3px solid var(--line);border-top-color:var(--c);border-radius:50%;margin:0 auto 10px;animation:pl-spin 1s linear infinite}',
    '@keyframes pl-spin{to{transform:rotate(360deg)}}',
    '.rbtn{border:1.5px solid var(--c);background:#fff;color:var(--c);border-radius:999px;padding:5px 14px;font-weight:700;font-size:13px}',
    '.rbtn.done{border-color:var(--line);color:var(--muted)}',
    '.render .rbtn{background:var(--c);border-color:var(--c);color:var(--on);padding:8px 18px;font-size:14px;margin-top:12px}',
    '.render .ract{position:absolute;left:14px;bottom:14px}.render .ract .rbtn{margin-top:0;box-shadow:0 2px 8px rgba(0,0,0,.18)}',
    // Con chat, el botón del render va debajo de donde se escribe: a la vista, a todo lo ancho.
    '.rver{display:flex}.rver:empty{display:none}',
    '.rver .rbtn{flex:1;display:flex;align-items:center;justify-content:center;gap:8px;background:var(--c);border-color:var(--c);color:var(--on);padding:10px 18px;font-size:14px}',
    '.rver .rbtn svg{width:18px;height:18px;flex:none}.rver .rbtn:disabled{opacity:.55;cursor:default}',
    '.center.con-render .rver .rbtn{box-shadow:0 2px 10px rgba(31,27,23,.14)}',
    // Con render listo, «Otra imagen» va encima de la etiqueta «Imagen ilustrativa».
    '.render .ract.otra{bottom:50px}',
    // Primer paso: cómo quiere planificar. Mismo alto que el planificador: la página no salta al elegir.
    '.start,.step{min-height:690px;padding:40px 28px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:28px;text-align:center}',
    '.start h3,.step h3{margin:0;font-size:24px;font-weight:700;letter-spacing:-.01em;line-height:1.25}',
    '.sub{margin:8px auto 0;color:var(--muted);font-size:15px;max-width:520px;text-wrap:balance}',
    // La bienvenida: un halo suave del color de marca, Tino que saluda y el título más grande.
    '.start{background:radial-gradient(80% 55% at 50% 0%,var(--c-soft),transparent 72%)}',
    '.start h3{font-size:30px}',
    '.shead{display:flex;flex-direction:column;align-items:center}',
    // Grande, para que se vea su cara; el globo sale a la altura de la cabeza.
    '.hola{display:flex;align-items:flex-start;gap:12px;margin-bottom:16px}.hola .tino svg{width:132px;height:146px}',
    '.hola .globo{margin-top:26px;padding:12px 18px;font-size:16px}',
    '.globo{background:#fff;border:1px solid var(--line);border-radius:16px 16px 16px 4px;padding:9px 14px;font-size:14px;color:var(--ink);box-shadow:0 4px 14px rgba(31,27,23,.06);text-align:left}',
    '.modes{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:20px;width:100%;max-width:980px}',
    '.mode{display:flex;flex-direction:column;align-items:stretch;gap:0;text-align:left;background:#fff;border:1px solid var(--line);border-radius:20px;padding:0;overflow:hidden;color:var(--ink);box-shadow:0 2px 10px rgba(31,27,23,.04);transition:border-color .15s,box-shadow .2s,transform .2s}',
    '.mode:hover,.mode:focus-visible{border-color:var(--c);box-shadow:0 14px 30px rgba(31,27,23,.12);transform:translateY(-4px);outline:0}',
    '.mode .ic{display:none}',
    '.mb{display:flex;flex-direction:column;gap:8px;padding:18px 20px 20px;flex:1}',
    // Cada forma de planificar con su ilustración, en los tonos de la marca.
    '.prev{position:relative;height:136px;background:var(--c-soft);overflow:hidden;display:flex;align-items:center;justify-content:center}',
    '.pgrid{display:grid;grid-template-columns:repeat(3,46px);grid-auto-rows:36px;gap:8px}',
    '.pcel{border-radius:9px;background:var(--c-mid);opacity:.7}.pcel.on{background:var(--c);opacity:1;box-shadow:0 0 0 3px #fff,0 6px 14px rgba(31,27,23,.18);transform:scale(1.08)}',
    '.pchat{display:flex;flex-direction:column;gap:8px;width:64%;margin-left:44px}',
    '.pb{height:16px;border-radius:999px;background:#fff;box-shadow:0 2px 6px rgba(31,27,23,.06)}.pb.a{width:78%}.pb.b{width:58%;align-self:flex-end;background:var(--c)}.pb.c{width:50%}',
    '.ptino{position:absolute;left:16px;bottom:10px}.ptino svg{width:30px;height:34px}',
    '.pf{position:relative;width:150px;height:96px;border-radius:12px;background:linear-gradient(#eef4f7,#fff);border:4px solid #fff;box-shadow:0 8px 18px rgba(31,27,23,.14);overflow:hidden;transform:rotate(-4deg)}',
    '.pf .sol{position:absolute;top:12px;right:18px;width:18px;height:18px;border-radius:50%;background:#f1c76a}',
    '.pf .m1{position:absolute;left:-14px;bottom:0;width:96px;height:58px;background:var(--c-mid);clip-path:polygon(0 100%,50% 0,100% 100%)}',
    '.pf .m2{position:absolute;left:46px;bottom:0;width:116px;height:46px;background:var(--c);clip-path:polygon(0 100%,50% 0,100% 100%)}',
    '.pup{position:absolute;left:calc(50% + 52px);bottom:16px;width:36px;height:36px;border-radius:50%;background:var(--c);color:var(--on);display:grid;place-items:center;box-shadow:0 6px 14px rgba(31,27,23,.22)}.pup svg{width:18px;height:18px}',
    '.mode:hover .pcel.on,.mode:focus-visible .pcel.on{transform:scale(1.14)}.mode:hover .pf,.mode:focus-visible .pf{transform:rotate(-1deg)}',
    '.pcel,.pf{transition:transform .25s}',
    // Lo que ofrece este planificador, debajo de las tarjetas.
    '.perks{list-style:none;margin:0;padding:0;display:flex;flex-wrap:wrap;justify-content:center;gap:10px 24px;color:var(--muted);font-size:13px}',
    '.perks li{display:flex;align-items:center;gap:6px}.perks svg{width:16px;height:16px;color:var(--ok);flex:none}',
    '.ic{width:48px;height:48px;border-radius:14px;display:grid;place-items:center;background:var(--c-soft);color:var(--c);flex:none}',
    '.ic svg{width:26px;height:26px}',
    '.mode b{font-size:17px;line-height:1.3}.mode small{color:var(--muted);font-size:14px;line-height:1.45;flex:1}',
    '.mode .go{color:var(--c);font-weight:700;font-size:14px;display:inline-flex;gap:6px;transition:gap .15s}.mode:hover .go,.mode:focus-visible .go{gap:10px}',
    '@media (prefers-reduced-motion:reduce){.mode,.pcel,.pf,.mode .go{transition:none}.mode:hover,.mode:focus-visible{transform:none}}',
    // Paso de la imagen: elegirla (o arrastrarla), verla y empezar.
    '.step .in{width:100%;max-width:560px;display:flex;flex-direction:column;gap:18px}',
    '.back{align-self:flex-start;background:none;border:0;padding:4px 0;color:var(--muted);font-size:14px}',
    '.back:hover:not(:disabled){color:var(--ink)}',
    '.drop{width:100%;min-height:240px;border:2px dashed var(--line);border-radius:18px;background:#fff;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;padding:24px;color:var(--ink)}',
    '.drop:hover,.drop:focus-visible,.drop.over{border-color:var(--c);background:var(--c-soft);outline:0}',
    '.drop b{font-size:15px}.drop small{color:var(--muted);font-size:13px}',
    '.pick{border-radius:18px;overflow:hidden;border:1px solid var(--line);background:#fff;text-align:left}',
    '.pick img{display:block;width:100%;height:300px;object-fit:contain;background:#f6f1ea}',
    '.pick .row{display:flex;justify-content:space-between;align-items:center;gap:12px;padding:10px 14px;border-top:1px solid var(--line);font-size:14px}',
    '.pick .row span{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:var(--muted)}',
    '.link{background:none;border:0;padding:0;color:var(--c);font-weight:700;font-size:14px;flex:none}',
    '.serr{color:var(--bad);background:var(--bad-bg);border-radius:12px;padding:10px 14px;font-size:14px;text-align:left}',
    '.step .primary{align-self:center;min-width:240px}.step .primary:disabled{opacity:.45;cursor:default;filter:none}',
    // Paso del catálogo: a todo el ancho y alto del bloque. Categorías a la izquierda, productos
    // con foto grande a la derecha y, abajo, siempre a la vista, lo elegido y «Siguiente».
    '.vit{display:flex;flex-direction:column;height:690px;text-align:left}',
    // En pantallas altas crece, dejando a la vista su encabezado, el pie y el menú del sitio.
    '@media (min-height:880px){.vit{height:min(100vh - 200px,900px)}}',
    '.vit-cab{display:flex;align-items:flex-end;justify-content:space-between;gap:16px 32px;padding:18px 28px 20px;border-bottom:1px solid var(--line)}',
    '.vit-cab .tx{min-width:0;display:flex;flex-direction:column;align-items:flex-start;gap:6px}',
    '.vit h3{margin:0;font-size:24px;font-weight:700;letter-spacing:-.01em;line-height:1.25;outline:0}',
    '.vit .sub{margin:0;max-width:none}',
    '.vit .busca{flex:0 1 340px;margin:0;height:44px;padding:0 16px}.vit .busca input{font-size:15px}',
    '.vit-cuerpo{flex:1;min-height:0;display:grid;grid-template-columns:248px minmax(0,1fr)}',
    '.vit-cats{display:flex;flex-direction:column;gap:2px;padding:20px 14px;border-right:1px solid var(--line);overflow-y:auto;scrollbar-width:thin}',
    '.vit-cats .lbl{padding:0 12px}',
    '.vcat{display:flex;align-items:center;justify-content:space-between;gap:10px;width:100%;flex:none;text-align:left;background:none;border:0;border-radius:10px;padding:10px 12px;color:var(--ink);font-size:14px;line-height:1.3}',
    '.vcat i{font-style:normal;font-size:12px;color:var(--muted);font-variant-numeric:tabular-nums}',
    '.vcat:hover{background:var(--soft)}.vcat:focus-visible{outline:2px solid var(--c);outline-offset:-2px}',
    '.vcat.on{background:var(--c-soft);color:var(--c);font-weight:700}.vcat.on i{color:var(--c)}',
    '.vit-lista{min-width:0;overflow-y:auto;scrollbar-width:thin;padding:22px 28px 28px}',
    '.vsec+.vsec{margin-top:34px}',
    '.vsec h4{display:flex;align-items:baseline;gap:8px;margin:0 0 14px;font-size:17px;font-weight:700;line-height:1.3}',
    '.vsec h4 i{font-style:normal;font-size:13px;font-weight:400;color:var(--muted)}',
    '.vgrid{display:grid;grid-template-columns:repeat(auto-fill,minmax(236px,1fr));gap:20px}',
    '.ficha{position:relative;display:flex;min-width:0}',
    '.ficha .fp{flex:1;min-width:0;display:flex;flex-direction:column;text-align:left;padding:0;background:#fff;border:1px solid var(--line);border-radius:16px;overflow:hidden;color:var(--ink);transition:border-color .15s,box-shadow .2s}',
    '.ficha .fp:hover:not(:disabled){border-color:var(--c-mid);box-shadow:0 10px 24px rgba(31,27,23,.1)}',
    '.ficha .fp:focus-visible{outline:2px solid var(--c);outline-offset:2px}',
    '.ficha.on .fp{border-color:var(--c);box-shadow:0 0 0 2px var(--c),0 10px 24px rgba(31,27,23,.12)}',
    // La foto en 3:2, como vienen del catálogo: se ven completas.
    '.ficha .ff{display:block;aspect-ratio:3/2;overflow:hidden;background:linear-gradient(135deg,#dfe7ee,#efe6d8)}',
    '.ficha .ff img{display:block;width:100%;height:100%;object-fit:cover;transition:transform .35s}',
    '.ficha .fp:hover .ff img{transform:scale(1.03)}',
    '.ficha .ft{flex:1;display:flex;flex-direction:column;gap:5px;padding:14px 16px 16px}',
    '.ficha .ft b{font-size:15px;line-height:1.3;overflow-wrap:anywhere}',
    '.ficha .ft small{color:var(--muted);font-size:13px;line-height:1.45;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}',
    '.ficha .ft .fpr{margin-top:auto;padding-top:6px;font-size:14px;font-weight:700;color:var(--c)}.ficha .ft .fpr.tbd{font-weight:400;font-size:13px;color:var(--muted)}',
    '.ficha .fk{position:absolute;top:12px;left:12px;width:30px;height:30px;border-radius:50%;background:var(--c);color:var(--on);display:grid;place-items:center;box-shadow:0 0 0 3px #fff;pointer-events:none;opacity:0;transform:scale(.6);transition:opacity .15s,transform .15s}',
    '.ficha .fk svg{width:17px;height:17px}.ficha.on .fk{opacity:1;transform:none}',
    '.ficha .fz{position:absolute;top:10px;right:10px;width:36px;height:36px;border:0;border-radius:50%;padding:0;background:rgba(31,27,23,.62);color:#fff;font-size:17px;line-height:1;opacity:0;transition:opacity .15s,background .15s}',
    '.ficha:hover .fz,.ficha .fz:focus-visible{opacity:1}.ficha .fz:hover{background:rgba(31,27,23,.9)}.ficha .fz:focus-visible{outline:2px solid #fff;outline-offset:-4px}',
    '@media (hover:none){.ficha .fz{opacity:1}}',
    // ── comparar en el planificador: miniaturas de los apartados ──
    // Sobre el escenario, arriba a la derecha, junto al lápiz y ⤢; en contenedores angostos, entre
    // la foto y el chat. No se mueven al cambiar de producto.
    '.comp{display:flex;flex-direction:column;gap:10px;min-width:0}.comp[hidden]{display:none}',
    '.minis{display:flex;flex-wrap:wrap;gap:10px}',
    '.mini{position:relative;flex:none}',
    '.mini .ver{display:block;width:84px;height:58px;padding:0;border:2px solid #fff;border-radius:12px;overflow:hidden;background:linear-gradient(135deg,#dfe7ee,#efe6d8);box-shadow:0 2px 8px rgba(31,27,23,.22);transition:box-shadow .15s}',
    '.mini .ver img{display:block;width:100%;height:100%;object-fit:cover}',
    '.mini .ver:hover:not(:disabled){box-shadow:0 0 0 2px var(--c-mid),0 2px 8px rgba(31,27,23,.22)}.mini .ver:disabled{opacity:.6;cursor:default}.mini .ver:focus-visible{outline:2px solid var(--c);outline-offset:3px}',
    '.mini.on .ver{box-shadow:0 0 0 3px var(--c),0 2px 8px rgba(31,27,23,.22)}',
    // El elegido, con su palomita: uno solo.
    '.mini .ok{position:absolute;left:5px;bottom:5px;width:22px;height:22px;border-radius:50%;background:var(--c);color:var(--on);display:grid;place-items:center;box-shadow:0 0 0 2px #fff;pointer-events:none}.mini .ok svg{width:13px;height:13px}',
    '.mini .x{position:absolute;top:-8px;right:-8px;width:24px;height:24px;border:2px solid #fff;border-radius:50%;padding:0;background:var(--ink);color:#fff;font-size:14px;line-height:1;display:grid;place-items:center}',
    ".mini .x::after{content:'';position:absolute;inset:-7px}.mini .x:hover:not(:disabled){background:var(--c);color:var(--on)}.mini .x:focus-visible{outline:2px solid var(--c);outline-offset:1px}.mini .x:disabled{opacity:.5;cursor:default}",
    '.mas{flex:none;width:84px;height:58px;border:1.5px dashed var(--c);border-radius:12px;padding:0;background:rgba(255,255,255,.94);color:var(--c);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:1px;font-size:12px;font-weight:700;line-height:1.2}',
    '.mas i{font-style:normal;font-weight:400;font-size:20px;line-height:1}.mas:hover:not(:disabled){background:var(--c-soft)}.mas:focus-visible{outline:2px solid var(--c);outline-offset:2px}.mas:disabled{opacity:.55;cursor:default}',
    // Sin escenario (el planificador no hace renders) no hay dónde ver el producto: su ficha, con la foto.
    '.visto{display:flex;flex-direction:column;gap:4px;background:#fff;border-radius:16px;padding:14px 16px 16px;text-align:left;box-shadow:0 6px 22px rgba(31,27,23,.18)}',
    '.visto b{font-size:17px;line-height:1.3;overflow-wrap:anywhere}',
    '.visto small{color:var(--muted);font-size:13px;line-height:1.45;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}',
    '.visto .fpr{font-size:14px;font-weight:700;color:var(--c)}.visto .fpr.tbd{font-weight:400;font-size:13px;color:var(--muted)}',
    '.visto .vf{display:block;width:100%;aspect-ratio:3/2;max-height:220px;object-fit:cover;border-radius:10px;margin-bottom:6px;cursor:zoom-in}',
    '@container (min-width:820px){',
    '.center.con-render>.comp:not([hidden]){display:contents}',
    // De a tres por fila: con más (la consola permite hasta cinco), otra fila, sin llegar al chat.
    '.center.con-render>.comp>.minis{position:absolute;z-index:2;top:38px;right:140px;width:max-content;max-width:272px;justify-content:flex-end}',
    // El ojo de las marcas aparece y desaparece: va debajo de ⤢ para que las miniaturas no se corran.
    '.center.con-comp .render .ojo{top:60px;right:14px}',
    // La píldora del precio termina donde empiezan las miniaturas (hasta tres, contando «Agregar»).
    '.center.con-comp .render .pildora{max-width:calc(100% - 418px)}',
    // La etiqueta de la imagen, siempre debajo de la píldora: no salta al pasar de una foto a un render.
    '.center.con-comp .render .tag:not(.arriba){top:14px;bottom:auto}.center.con-comp .render.con-pildora .tag:not(.arriba){top:52px}',
    '.center:not(.con-render)>.comp{transition:margin-left .26s ease}.body.con-cajon>.center:not(.con-render)>.comp{margin-left:304px}',
    // Con el cajón abierto, las miniaturas siguen a la vista si hay ancho para ellas y la píldora.
    '.body.con-cajon>.center.con-render>.comp{visibility:hidden}.body.con-cajon>.center.con-comp .render .pildora{max-width:calc(100% - 376px)}',
    // Ahí la ficha va acostada: la foto a la izquierda, completa, y el chat conserva su alto.
    '.visto.con-foto{display:grid;grid-template-columns:260px minmax(0,1fr);grid-template-rows:auto auto 1fr;column-gap:20px;align-items:start;justify-items:start}',
    '.visto.con-foto .vf{grid-row:1/-1;margin:0}.visto.con-foto>:not(.vf){grid-column:2}}',
    '@container (min-width:1100px){.body.con-cajon>.center.con-render>.comp>.minis{visibility:visible}.body.con-cajon>.center.con-comp .render .pildora{max-width:calc(100% - 714px)}}',
    '@container (max-width:819px){.visto{padding:12px 14px;border:1px solid var(--line);box-shadow:none}.visto b{font-size:15px}.visto small{-webkit-line-clamp:2}',
    '.minis{padding-top:4px}.mini .ver{border-color:var(--line);border-width:1px}}',
    '@media (prefers-reduced-motion:reduce){.mini .ver,.center:not(.con-render)>.comp{transition:none}}',
    // Mientras cargan: la silueta de las tarjetas.
    '.fsil{border-radius:16px;border:1px solid var(--line);background:#fff;overflow:hidden}.fsil::before{content:"";display:block;aspect-ratio:3/2;background:var(--soft)}.fsil::after{content:"";display:block;height:14px;width:60%;margin:18px 16px 46px;border-radius:7px;background:var(--soft)}',
    '.vaviso{display:flex;flex-wrap:wrap;align-items:center;gap:10px 14px;color:var(--muted);font-size:14px;margin:0}',
    // El botón al centro (y a todo el ancho en el teléfono): en la esquina lo taparía el botón
    // flotante de WhatsApp o de chat que suelen tener los sitios.
    '.vit-pie{display:grid;grid-template-columns:minmax(0,1fr) auto minmax(0,1fr);align-items:center;gap:24px;padding:14px 28px;border-top:1px solid var(--line);background:#fff}',
    '.vit-sel{min-width:0;display:flex;align-items:center;gap:14px;color:var(--muted);font-size:14px}',
    '.vit-sel img,.vit-sel .ph{display:block;width:66px;height:44px;border-radius:8px;object-fit:cover;flex:none;background:linear-gradient(135deg,#dfe7ee,#efe6d8)}',
    // Los marcados, cada uno con su × para quitarlo sin buscarlo en la lista.
    '.vmini{position:relative;flex:none}.vmini+.vmini{margin-left:-2px}',
    '.vmini .x{position:absolute;top:-8px;right:-8px;width:22px;height:22px;border:2px solid #fff;border-radius:50%;padding:0;background:var(--ink);color:#fff;font-size:13px;line-height:1;display:grid;place-items:center}',
    ".vmini .x::after{content:'';position:absolute;inset:-7px}.vmini .x:hover{background:var(--c);color:var(--on)}.vmini .x:focus-visible{outline:2px solid var(--c);outline-offset:1px}",
    '.vit-tope{grid-column:1/-1;margin:0;padding:8px 14px;border-radius:10px;background:var(--c-soft);color:var(--ink);font-size:14px;text-align:center}.vit-tope[hidden]{display:none}',
    '.vit-sel .st{min-width:0;display:flex;flex-direction:column}',
    '.vit-sel b{color:var(--ink);font-size:15px;line-height:1.3;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.vit-sel small{font-size:13px}',
    '.vit-sel .serr{padding:8px 12px}',
    '.vit-pie .primary{min-width:240px;font-size:15px}.vit-pie .primary:disabled{opacity:.45;cursor:default;filter:none}',
    '.vit-pie .primary:focus-visible{outline:2px solid var(--c);outline-offset:2px}',
    // Con dos o tres marcados y poco ancho, las miniaturas valen más que el texto.
    '@container (max-width:1099px){.vit-sel .st.varios small{display:none}}',
    '@media (prefers-reduced-motion:reduce){.ficha .fp,.ficha .ff img,.ficha .fk,.ficha .fz{transition:none}.ficha .fp:hover .ff img{transform:none}}',
    // Angosto: las categorías en una fila que se desliza y los productos de dos en dos.
    '@container (max-width:819px){.vit{height:86vh;height:86svh;min-height:520px;max-height:820px}',
    '.vit-cab{flex-direction:column;align-items:stretch;gap:10px;padding:10px 16px 12px}.vit-cab .tx{gap:2px}.vit h3{font-size:19px}.vit .sub{display:none}.vit .busca{flex:none;height:42px}',
    '.vit-cuerpo{display:flex;flex-direction:column}',
    '.vit-cats{flex:none;flex-direction:row;gap:8px;padding:12px 16px;border-right:0;border-bottom:1px solid var(--line);overflow-x:auto;overflow-y:hidden;scrollbar-width:none}.vit-cats .lbl{display:none}',
    '.vcat{width:auto;white-space:nowrap;border:1px solid var(--line);background:#fff;border-radius:999px;padding:8px 14px;gap:6px}.vcat.on{background:var(--c);border-color:var(--c);color:var(--on)}.vcat.on i{color:inherit;opacity:.8}',
    '.vit-lista{flex:1;min-height:0;padding:16px}.vsec+.vsec{margin-top:26px}.vsec h4{font-size:16px;margin-bottom:10px}',
    '.vgrid{grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}.ficha .ft{padding:10px 10px 12px}.ficha .ft b{font-size:14px}.ficha .ft small{display:none}.ficha .ft .fpr{padding-top:2px;font-size:13px}.ficha .ft .fpr.tbd{font-size:12px}',
    '.ficha .fk{top:9px;left:9px;width:26px;height:26px}.ficha .fz{top:7px;right:7px;width:30px;height:30px;font-size:14px;background:rgba(31,27,23,.45)}',
    '.vit-pie{display:flex;flex-direction:column;align-items:stretch;gap:8px;padding:10px 16px 12px}.vit-sel{gap:10px;font-size:13px}.vit-sel img,.vit-sel .ph{width:54px;height:36px;border-radius:6px}.vit-sel{min-height:44px}.vit-tope{font-size:13px;padding:7px 10px}',
    '.vit-sel .st{flex:1;flex-direction:row;align-items:baseline;justify-content:space-between;gap:10px}.vit-sel b{font-size:14px;min-width:0}.vit-sel small{flex:none;font-size:12px}.vit-pie .primary{min-width:0}}',
    // Angosto: las formas de planificar en filas compactas (ícono a la izquierda), una debajo de otra.
    '@container (max-width:819px){.start,.step{min-height:0;padding:28px 16px;gap:22px}.start h3,.step h3{font-size:21px}.pick img{height:220px}.step .primary{align-self:stretch}',
    '.modes{gap:12px}.mode{flex-direction:row;align-items:flex-start;gap:14px;padding:16px;border-radius:18px}.prev{display:none}.mode .ic{display:grid;width:44px;height:44px}',
    '.mb{padding:0;gap:4px}.mode b{font-size:16px}.mode small{font-size:13px}.mode .go{font-size:13px}.start h3{font-size:22px}.hola{margin-bottom:10px;gap:8px}.hola .tino svg{width:104px;height:115px}.hola .globo{margin-top:16px;padding:10px 14px;font-size:15px}.perks{flex-direction:column;align-items:flex-start;gap:6px}}',
    // Una columna en contenedores angostos (el ancho del bloque, no de la ventana):
    // chat y render → presupuesto y proyecto → propuesta y detalles → botones.
    '@container (max-width:819px){.body,.body.sin-izq{grid-template-columns:1fr;height:auto}.left{overflow:visible}.prods{flex:none;max-height:340px}.center{order:1;overflow:visible}.left{order:2;border-right:0;border-top:1px solid var(--line)}',
    '.col{padding:20px 16px}.head{padding:18px 16px}',
    '.foot{flex-direction:column;align-items:stretch;padding:10px 16px;gap:8px}.fizq{flex-direction:column;gap:2px}.fnote::after{content:none}.fder{margin-left:0;flex-direction:column;align-items:stretch;gap:8px}.powered{text-align:center}.btns>*{flex:1}.center>.chat{flex:none}.log{flex:none;height:300px}.money input{font-size:26px}',
    // Angosto no hay espacio para superponer: el render arriba y el chat debajo.
    '.center.con-render{display:flex;flex-direction:column;gap:12px}.center.con-render>.render{height:260px}.center.con-render>.render.empty{padding-right:16px}',
    '.center.con-render>.chat{position:static;width:auto;height:auto;min-height:0;background:var(--soft);border:1px solid var(--line);border-radius:16px;padding:12px}',
    '.center.con-render .log>:first-child{margin-top:0}',
    // Angosto: el catálogo en el chat es una tira de tarjetas que se desliza de lado, encima de donde se escribe.
    '.cajon,.asa{display:none}.body.con-cajon>.center:not(.con-render)>.chat{margin-left:0}.body.con-cajon .render .pildora{left:14px;max-width:calc(100% - 80px)}',
    '.tira{display:flex;flex-direction:column;gap:8px;background:#fff;border:1px solid var(--line);border-radius:14px;padding:10px 10px 12px}',
    '.tira .vcab{gap:6px}.tira .vcab .x{width:28px;height:28px}',
    '.tira .vtipos{gap:8px}.tira .chips{flex-wrap:nowrap;overflow-x:auto;scrollbar-width:none}.tira .chip{flex:none}',
    '.tira .prods{flex:none;flex-direction:row;min-height:0;max-height:none;overflow-x:auto;overflow-y:hidden;gap:8px;padding:0 0 4px;scroll-snap-type:x proximity}',
    '.tira .prod{flex:none;width:136px;flex-direction:column;align-items:stretch;gap:6px;scroll-snap-align:start}',
    '.tira .prod img,.tira .prod .ph{width:100%;height:84px}',
    '.tira .prod b{font-size:13px;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}',
    '.tira .prods>.hint{margin:0}}',
  ].join('');

  // ── vista ───────────────────────────────────────────────────────────────
  var host, root, ui = {};

  function el(tag, cls, texto) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (texto != null) n.textContent = texto;
    return n;
  }
  function boton(cls, texto, accion) {
    var b = el('button', cls, texto);
    b.type = 'button';
    b.addEventListener('click', function () { if (!ocupado) accion(); });
    return b;
  }
  /**
   * Un botón que solo cambia lo que se ve (una categoría del catálogo): no le
   * pide nada al servidor que choque con lo que está en curso, así que funciona
   * aunque el planificador esté ocupado guardando o esperando a Tino.
   */
  function botonLibre(cls, texto, accion) {
    var b = el('button', cls, texto);
    b.type = 'button';
    b.addEventListener('click', accion);
    return b;
  }

  function soltar() {
    pulsando = false;
    if (!trasSoltar) return;
    var hacer = trasSoltar;
    trasSoltar = null;
    setTimeout(hacer, 0);
  }

  /**
   * El monto como se escribe: miles con coma y, después del primer punto, hasta
   * dos decimales («25000.5» → «25,000.5»). Antes el punto se borraba y
   * «25000.50» quedaba en Q 2,500,050.
   */
  function textoMonto(valor) {
    var s = String(valor || '');
    var i = s.indexOf('.');
    var entero = (i < 0 ? s : s.slice(0, i)).replace(/[^\d]/g, '').replace(/^0+(?=\d)/, '').slice(0, 12);
    if (i < 0) return entero ? Number(entero).toLocaleString('en-US') : '';
    var dec = s.slice(i + 1).replace(/[^\d]/g, '').slice(0, 2);
    return (entero ? Number(entero).toLocaleString('en-US') : '0') + '.' + dec;
  }

  /** El número de lo que escribió en el presupuesto («25,000.50» → 25000.5); 0 si no hay. */
  function montoDe(valor) {
    var t = textoMonto(valor).replace(/,/g, '');
    var n = Number(t);
    return isFinite(n) ? n : 0;
  }

  function montar() {
    var destino = document.querySelector(script.getAttribute('data-target') || '');
    host = el('div');
    host.setAttribute('data-stackline-planner', '');
    // Páginas con scroll suave (Lenis, Locomotive…) capturan la rueda en toda
    // la ventana: sin esto el chat y las opciones no se podrían desplazar.
    host.setAttribute('data-lenis-prevent', '');
    host.setAttribute('data-scroll-ignore', '');
    if (destino) destino.appendChild(host);
    else script.parentNode.insertBefore(host, script.nextSibling);
    root = host.attachShadow ? host.attachShadow({ mode: 'open' }) : host;
    root.addEventListener('pointerdown', function () { pulsando = true; }, true);
    // Sus imágenes no se arrastran: al soltarlas pasarían por una foto que el visitante trae de su carpeta.
    root.addEventListener('dragstart', function (e) { if (e.target && e.target.tagName === 'IMG') e.preventDefault(); });
    // Las del resto de la página sí, pero van marcadas para reconocerlas (traeArchivo).
    document.addEventListener('dragstart', function (e) {
      try { e.dataTransfer.setData(DE_LA_PAGINA, '1'); } catch (x) { /* el navegador no lo permite: se tratan como archivo */ }
    });
    // Al soltar fuera del planificador también termina; el clic ya se despachó cuando corre trasSoltar.
    window.addEventListener('pointerup', soltar, true);
    window.addEventListener('pointercancel', soltar, true);

    var color = ACCENT || (/^#[0-9a-f]{6}$/i.test(config.accent || '') ? config.accent : '#8B6549');
    var style = el('style'); style.textContent = CSS; root.appendChild(style);
    var pl = el('section', 'pl');
    ui.pl = pl;
    pl.setAttribute('aria-label', config.title || T.title);
    pl.style.setProperty('--c', color);
    pl.style.setProperty('--on', contraste(color));
    pl.style.setProperty('--c-soft', mezclar(color, '#ffffff', 0.88));
    pl.style.setProperty('--c-mid', mezclar(color, '#ffffff', 0.55));
    ui.color = color;

    var head = el('header', 'head');
    // Con chat: Tino (igual que en el chat web) junto al título y que responde en segundos.
    var izqH = el('div', 'hleft');
    if (config.chat) {
      var fig = el('span', 'tino');
      fig.innerHTML = tino(color, 'cab');
      izqH.appendChild(fig);
    }
    var titulo = el('div', 'htit');
    titulo.appendChild(el('h2', null, config.title || T.title));
    if (config.chat) titulo.appendChild(el('small', null, T.online));
    izqH.appendChild(titulo);
    head.appendChild(izqH);
    // Cuánto quiere invertir: arriba, siempre a la vista y fuera del render.
    var presu = el('div', 'presu');
    ui.presu = presu;
    var lbl = el('label', 'lbl', T.budget);
    lbl.htmlFor = 'pl-budget';
    var money = el('div', 'money');
    money.appendChild(el('span', null, simbolo()));
    ui.budget = el('input');
    // Con punto decimal (Q 25,000.50): el teclado del teléfono lo trae.
    ui.budget.inputMode = 'decimal';
    ui.budget.autocomplete = 'off';
    ui.budget.id = 'pl-budget';
    ui.budget.title = T.budgetHint;
    ui.budget.addEventListener('input', function () { ui.budget.value = textoMonto(ui.budget.value); });
    // Guardar repinta el planificador: si la persona soltó el campo apretando un botón
    // (una categoría, por ejemplo) y ese botón se reemplaza antes de que suelte, el clic
    // se pierde. Mientras aprieta, se guarda al soltar, después de su clic.
    ui.budget.addEventListener('change', function () {
      var valor = ui.budget.value;
      if (pulsando) trasSoltar = function () { guardarPresupuesto(valor); };
      else guardarPresupuesto(valor);
    });
    ui.budget.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); ui.budget.blur(); } });
    money.appendChild(ui.budget);
    presu.appendChild(lbl);
    presu.appendChild(money);
    var derecha = el('div', 'hright');
    derecha.appendChild(presu);
    ui.reset = boton('reset', null, reiniciar);
    var giro = el('span');
    giro.innerHTML = ICONOS.reiniciar;
    ui.reset.appendChild(giro.firstChild);
    ui.reset.appendChild(el('span', 'rtxt', T.reset));
    // En el teléfono queda solo el ícono: el nombre va como etiqueta accesible y título.
    ui.reset.setAttribute('aria-label', T.reset);
    ui.reset.title = T.reset;
    derecha.appendChild(ui.reset);
    head.appendChild(derecha);
    // Precio y medidas de lo que está en pantalla: va sobre el render (o arriba del chat).
    // Lo que aparece en el escenario mientras arrastran una imagen (solo con renders: es la foto del diseño).
    ui.capa = el('div', 'capa');
    var capaIc = el('span', 'ic');
    capaIc.innerHTML = ICONOS.upload;
    ui.capa.appendChild(capaIc);
    ui.capa.appendChild(el('b', null, T.dropTitle));
    ui.capa.appendChild(el('span', null, T.dropHint));
    ui.pill = el('div', 'pildora');
    ui.pill.setAttribute('aria-live', 'polite');
    ui.pill.hidden = true;

    // Los pasos previos: cómo quiere planificar y, según eso, con qué imagen o qué producto.
    ui.start = el('div', 'start');
    ui.image = el('div', 'step');
    ui.vitrina = el('div', 'vit');
    ui.stepFile = el('input');
    ui.stepFile.type = 'file';
    // Cualquier imagen que el navegador pueda abrir: se convierte a JPG antes de subirla.
    ui.stepFile.accept = 'image/*';
    ui.stepFile.className = 'sr';
    ui.stepFile.tabIndex = -1;
    ui.stepFile.addEventListener('change', function () {
      var f0 = ui.stepFile.files && ui.stepFile.files[0];
      ui.stepFile.value = '';
      if (f0) elegirImagen(f0);
    });
    pintarInicio();

    var body = el('div', 'body');
    ui.body = body;
    // Izquierda: el catálogo. Sin catálogo a la vista (chat o imagen) la columna no se muestra.
    var left = el('div', 'col left');
    ui.left = left;
    // El catálogo: tipos, categorías y productos. Solo al planificar con catálogo
    // (con chat o desde una imagen, el agente busca los productos).
    var secTipo = el('div', 'sec cat');
    secTipo.appendChild(el('span', 'lbl', T.project));
    // Fuera de ui.types: al repintar la lista no pierde el foco mientras escribe.
    ui.buscaLado = crearBuscador(function () { pintarTipos(); });
    secTipo.appendChild(ui.buscaLado.caja);
    ui.types = el('div', 'tipos');
    secTipo.appendChild(ui.types);
    left.appendChild(secTipo);
    ui.catalogo = secTipo;

    // La foto del espacio: base del render (opcional). Con chat se adjunta con
    // el clip, como en el chat web; sin chat va debajo de los detalles.
    var conFoto = !!(config.features && config.features.renders);
    if (conFoto) {
      ui.file = el('input');
      ui.file.type = 'file';
      ui.file.accept = 'image/jpeg,image/png,image/webp';
      ui.file.className = 'sr';
      ui.file.tabIndex = -1;
      ui.file.addEventListener('change', function () { var f0 = ui.file.files && ui.file.files[0]; ui.file.value = ''; if (f0) subirFoto(f0); });
    }

    // Centro: con renders, el render a todo el escenario y el chat flotando encima
    // (a la derecha y abajo); sin renders, solo el chat. Alto fijo: los mensajes hacen scroll.
    var center = el('div', 'col center' + (config.features && config.features.renders ? ' con-render' : ''));
    ui.center = center;
    if (config.features && config.features.renders) {
      ui.render = el('div', 'render empty');
      ui.render.setAttribute('aria-live', 'polite');
      center.appendChild(ui.render);
    }
    // Los productos que está comparando (con chat: sin él, el catálogo está siempre a la vista).
    if (config.chat) {
      ui.comp = el('div', 'comp');
      ui.comp.setAttribute('role', 'group');
      ui.comp.setAttribute('aria-label', T.cmpLabel);
      ui.comp.hidden = true;
      center.appendChild(ui.comp);
    }
    // Tino flotando con su nubecita mientras responde o prepara el render. Fuera de lo que se
    // vuelve a pintar, para que no se reinicie su animación. Es adorno: lo que pasa ya se anuncia aparte.
    if (config.chat && ui.render) {
      ui.espera = el('div', 'espera');
      ui.espera.setAttribute('aria-hidden', 'true');
      var flota = el('span', 'tino');
      flota.innerHTML = tino(color, 'flota');
      ui.espera.appendChild(flota);
      var suNube = nube();
      ui.espera.appendChild(suNube.caja);
      ui.pensando = suNube.texto;
      center.appendChild(ui.espera);
    }
    // El chat en su propio contenedor: mensajes, cambios rápidos, foto adjunta y donde se escribe.
    var chat = el('div', 'chat');
    center.appendChild(chat);
    ui.color = color;
    // Sin renders no hay escenario: la píldora va arriba del chat.
    if (!ui.render) chat.appendChild(ui.pill);
    ui.log = el('div', 'log');
    ui.log.setAttribute('aria-live', 'polite');
    ui.log.addEventListener('scroll', desvanecer, { passive: true });
    // Si estaba al final, sigue al final cuando su alto cambia (aparecen los
    // cambios rápidos, el encabezado se acomoda, cargan las fuentes del sitio).
    if (window.ResizeObserver) new ResizeObserver(seguirAlFinal).observe(ui.log);
    if (document.fonts && document.fonts.ready) document.fonts.ready.then(seguirAlFinal);
    chat.appendChild(ui.log);
    ui.alts = el('div', 'alts');
    chat.appendChild(ui.alts);
    if (config.chat && conFoto) {
      // La foto adjunta, encima de donde se escribe.
      ui.tray = el('div', 'tray');
      chat.appendChild(ui.tray);
    }
    if (config.chat) {
      // El catálogo en el chat: cajón a la izquierda en pantallas amplias, tira encima
      // de donde se escribe en las angostas (el CSS muestra uno u otro). Con chat, al
      // planificar con catálogo también es el cajón (desplegado al empezar).
      ui.cajon = el('div', 'cajon');
      // Buscar en el cajón lo deja abierto aunque la siguiente respuesta de Tino no traiga catálogo.
      ui.buscaVivo = crearBuscador(function (texto) {
        if (texto.trim()) { local.catAbierto = true; guardar(); }
        pintarCatalogoVivo();
      });
      ui.tira = el('div', 'tira');
      [ui.cajon, ui.tira].forEach(function (n) {
        n.setAttribute('role', 'region');
        n.setAttribute('aria-label', T.catTitle);
        n.addEventListener('keydown', function (e) { if (e.key === 'Escape') { e.preventDefault(); cerrarCatalogoVivo(); } });
      });
      ui.tira.hidden = true;
      ui.cajon.inert = true;
      chat.appendChild(ui.tira);
      // Sacar el catálogo a mano: un icono pequeño que asoma al acercar el cursor al borde izquierdo.
      ui.asa = el('button', 'asa');
      ui.asa.type = 'button';
      ui.asa.innerHTML = ICONOS.catalog;
      ui.asa.title = T.catOpen;
      ui.asa.setAttribute('aria-label', T.catOpen);
      ui.asa.hidden = true;
      ui.asa.addEventListener('click', abrirCatalogoVivo);
    }
    if (config.chat) {
      var ask = el('form', 'ask');
      if (conFoto) {
        ui.clip = el('button', 'clip');
        ui.clip.type = 'button';
        // El de imagen (como la opción «a partir de una imagen»): lo que se adjunta es una foto.
        ui.clip.innerHTML = ICONOS.image;
        ui.clip.title = T.attach;
        ui.clip.setAttribute('aria-label', T.attach);
        ui.clip.addEventListener('click', function () { if (!ocupado) ui.file.click(); });
        ask.appendChild(ui.clip);
        ask.appendChild(ui.file);
      }
      ui.input = el('textarea');
      ui.input.rows = 1;
      ui.input.maxLength = config.maxMessageLength || 600;
      ui.input.setAttribute('aria-label', T.placeholder);
      ui.input.addEventListener('keydown', function (e) {
        if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); enviar(); }
        else if (e.key === 'Escape' && catalogoAMostrar()) { e.preventDefault(); cerrarCatalogoVivo(); }
      });
      ui.input.addEventListener('input', function () {
        ui.input.style.height = 'auto';
        ui.input.style.height = Math.min(ui.input.scrollHeight, 140) + 'px';
      });
      // Al empezar a escribir ya se cargan los productos: al enviar, el catálogo se abre filtrado por lo que dijo.
      ui.input.addEventListener('focus', function () { if (catalogoEnChat()) cargarTodos(); });
      ui.send = el('button', 'send');
      ui.send.innerHTML = SEND;
      ui.send.title = T.send;
      ui.send.setAttribute('aria-label', T.send);
      ui.send.type = 'submit';
      ask.addEventListener('submit', function (e) { e.preventDefault(); enviar(); });
      ask.appendChild(ui.input);
      ask.appendChild(ui.send);
      chat.appendChild(ask);
      // «Ver render» / «Otra imagen» debajo de donde se escribe (lo pinta pintarRender).
      if (ui.render) {
        ui.rver = el('div', 'rver');
        chat.appendChild(ui.rver);
      }
    } else {
      // Sin chat, las medidas (o la cantidad) del producto elegido se escriben
      // aquí y arman la propuesta. Con chat se dicen en la conversación.
      ui.medir = el('div');
      chat.appendChild(ui.medir);
    }

    // Sin chat, la foto del espacio va en la columna del catálogo (sin chat solo
    // se planifica con catálogo). Con chat se adjunta con el clip.
    if (conFoto && !config.chat) {
      ui.photo = el('div', 'sec');
      left.appendChild(ui.photo);
      left.appendChild(ui.file);
    }

    body.appendChild(left);
    body.appendChild(center);
    if (ui.cajon) {
      body.appendChild(ui.cajon);
      body.appendChild(ui.asa);
      body.addEventListener('pointermove', asomar);
      body.addEventListener('pointerleave', function () { ui.asa.classList.remove('asoma'); });
    }

    var foot = el('footer', 'foot');
    ui.foot = foot;
    var izq = el('div', 'fizq');
    ui.fizq = izq;
    izq.appendChild(el('span', 'fnote', T.note));
    ui.kept = el('span', 'kept');
    izq.appendChild(ui.kept);
    foot.appendChild(izq);
    var der = el('div', 'fder');
    // «Contactar a un asesor»: no se crea cotización; abre el WhatsApp de la empresa con el diseño escrito.
    ui.btns = el('div', 'btns');
    der.appendChild(ui.btns);
    // La firma: enlace a Corvex (nueva pestaña) si el servicio trae la URL; si no, texto.
    var firma = el('div', 'powered');
    if (/^https:\/\//.test(config.poweredByUrl || '')) {
      var a = el('a', null, T.powered);
      a.href = config.poweredByUrl;
      a.target = '_blank';
      a.rel = 'noopener';
      firma.appendChild(a);
    } else firma.textContent = T.powered;
    der.appendChild(firma);
    foot.appendChild(der);

    pl.appendChild(head);
    pl.appendChild(ui.start);
    pl.appendChild(ui.image);
    pl.appendChild(ui.vitrina);
    pl.appendChild(ui.stepFile);
    pl.appendChild(body);
    pl.appendChild(foot);
    if (ui.render) prepararArrastre();
    // Nada a la vista hasta saber qué paso toca (mostrar): sin parpadeos al cargar.
    ui.start.hidden = ui.image.hidden = ui.vitrina.hidden = ui.body.hidden = ui.foot.hidden = ui.reset.hidden = ui.presu.hidden = true;
    root.appendChild(pl);
  }

  // ── primeros pasos ─────────────────────────────────────────────────────
  /**
   * Las formas de planificar que este planificador puede ofrecer: con chat si
   * tiene un agente que conversa; a partir de una imagen si además hace renders
   * (la imagen se guarda como la foto del diseño, que solo existe con renders,
   * y sin catálogo a la vista es el agente quien arma la propuesta).
   */
  function modos() {
    var m = ['catalog'];
    if (config.chat) m.push('chat');
    if (config.chat && config.features && config.features.renders && config.rendersMax > 0) m.push('image');
    return m;
  }

  /**
   * La columna del catálogo a la izquierda: al planificar con catálogo sin chat. Con chat
   * el catálogo es el cajón (desplegado al planificar con catálogo); con chat o imagen,
   * la propuesta sale de la conversación.
   */
  function conCatalogo() {
    return !ui.cajon && local.mode !== 'chat' && local.mode !== 'image';
  }

  /** Qué se ve: las formas de planificar, el paso de la imagen o del catálogo, o el planificador. */
  function mostrar() {
    var paso = pasoCatalogo ? 'catalog' : local.mode ? 'plan' : pasoImagen ? 'image' : 'start';
    ui.start.hidden = paso !== 'start';
    ui.image.hidden = paso !== 'image';
    ui.vitrina.hidden = paso !== 'catalog';
    ui.body.hidden = paso !== 'plan';
    ui.foot.hidden = false;
    ui.fizq.hidden = paso !== 'plan';
    ui.btns.hidden = paso !== 'plan';
    ui.foot.classList.toggle('solo-firma', paso !== 'plan');
    ui.reset.hidden = paso !== 'plan';
    ui.presu.hidden = paso !== 'plan';
    ui.catalogo.hidden = !conCatalogo();
    // La izquierda solo tiene el catálogo: sin él, el centro toma su lugar.
    ui.left.hidden = !conCatalogo();
    ui.body.classList.toggle('sin-izq', !conCatalogo());
  }

  function pintarInicio() {
    ui.start.textContent = '';
    var cab = el('div', 'shead');
    if (config.chat) {
      // Tino saluda (como en el chat web).
      var hola = el('div', 'hola');
      var fig = el('span', 'tino');
      fig.innerHTML = tino(ui.color, 'hola');
      hola.appendChild(fig);
      hola.appendChild(el('span', 'globo', f(T.startHello, { n: T.tinoName })));
      cab.appendChild(hola);
    }
    cab.appendChild(el('h3', null, T.startTitle));
    cab.appendChild(el('p', 'sub', T.startHint));
    ui.start.appendChild(cab);
    var textos = {
      catalog: [T.modeCatalog, T.modeCatalogHint],
      chat: [T.modeChat, f(T.modeChatHint, { n: T.tinoName })],
      image: [T.modeImage, T.modeImageHint],
    };
    var lista = el('div', 'modes');
    modos().forEach(function (m) {
      var b = boton('mode', null, function () { elegirModo(m); });
      b.setAttribute('data-mode', m);
      // En el teléfono va el ícono; en pantallas amplias, la ilustración.
      var ic = el('span', 'ic');
      ic.innerHTML = ICONOS[m];
      b.appendChild(ic);
      b.appendChild(ilustracion(m));
      var cuerpo = el('span', 'mb');
      cuerpo.appendChild(el('b', null, textos[m][0]));
      cuerpo.appendChild(el('small', null, textos[m][1]));
      var ir = el('span', 'go', T.modeGo);
      ir.appendChild(el('span', null, '→'));
      cuerpo.appendChild(ir);
      b.appendChild(cuerpo);
      lista.appendChild(b);
    });
    ui.start.appendChild(lista);
    // Lo que ofrece este planificador según su configuración.
    var ventajas = [T.perkPrices];
    if (config.features && config.features.renders && config.rendersMax > 0) ventajas.push(T.perkRenders);
    if (config.features && config.features.contact) ventajas.push(T.perkAdvisor);
    var fila = el('ul', 'perks');
    ventajas.forEach(function (v) {
      var li = el('li');
      var palomita = el('span');
      palomita.innerHTML = ICONOS.check;
      li.appendChild(palomita.firstChild);
      li.appendChild(el('span', null, v));
      fila.appendChild(li);
    });
    ui.start.appendChild(fila);
  }

  /** El dibujo de cada forma de planificar (sin texto ni datos: solo formas en los colores de la marca). */
  function ilustracion(m) {
    var p = el('span', 'prev');
    p.setAttribute('aria-hidden', 'true');
    if (m === 'catalog') {
      var g = el('span', 'pgrid');
      for (var i = 0; i < 6; i++) g.appendChild(el('span', 'pcel' + (i === 4 ? ' on' : '')));
      p.appendChild(g);
    } else if (m === 'chat') {
      var c = el('span', 'pchat');
      c.appendChild(el('span', 'pb a'));
      c.appendChild(el('span', 'pb b'));
      c.appendChild(el('span', 'pb c'));
      p.appendChild(c);
      var t = el('span', 'ptino');
      t.innerHTML = tino(ui.color, 'prev');
      p.appendChild(t);
    } else {
      var foto = el('span', 'pf');
      foto.appendChild(el('i', 'sol'));
      foto.appendChild(el('i', 'm1'));
      foto.appendChild(el('i', 'm2'));
      p.appendChild(foto);
      var sube = el('span', 'pup');
      sube.innerHTML = ICONOS.upload;
      p.appendChild(sube);
    }
    return p;
  }

  function elegirModo(m) {
    if (m === 'image') {
      pasoImagen = true;
      errorImagen = null;
      mostrar();
      pintarPasoImagen();
      var zona = ui.image.querySelector('.drop');
      if (zona) zona.focus();
      return;
    }
    // Sin categorías no hay catálogo que mostrar: directo al planificador.
    if (m === 'catalog' && (config.categories || []).length) { abrirVitrina(); return; }
    local.mode = m;
    guardar();
    mostrar();
    cargarSesion();
  }

  function pintarPasoImagen() {
    ui.image.textContent = '';
    var caja = el('div', 'in');
    var volver = boton('back', '← ' + T.back, function () {
      if (subiendo) return;
      pasoImagen = false;
      soltarImagen();
      errorImagen = null;
      mostrar();
    });
    volver.disabled = subiendo;
    caja.appendChild(volver);
    var cab = el('div');
    cab.appendChild(el('h3', null, T.imageTitle));
    cab.appendChild(el('p', 'sub', T.imageHint));
    caja.appendChild(cab);

    if (imagen) {
      var vista = el('div', 'pick');
      var img = el('img');
      img.alt = '';
      img.src = imagen.url;
      // El navegador no la sabe abrir (p. ej. HEIC fuera de Safari): no se podría convertir ni subir.
      img.addEventListener('error', function () { soltarImagen(); errorImagen = T.imageBad; pintarPasoImagen(); });
      vista.appendChild(img);
      var fila = el('div', 'row');
      fila.appendChild(el('span', null, imagen.archivo.name || ''));
      var cambiar = boton('link', T.imageChange, function () { if (!subiendo) ui.stepFile.click(); });
      cambiar.disabled = subiendo;
      fila.appendChild(cambiar);
      vista.appendChild(fila);
      caja.appendChild(vista);
    } else {
      var zona = boton('drop', null, function () { ui.stepFile.click(); });
      var ic = el('span', 'ic');
      ic.innerHTML = ICONOS.upload;
      zona.appendChild(ic);
      zona.appendChild(el('b', null, T.imageDrop));
      zona.appendChild(el('small', null, T.imageFormats));
      zona.addEventListener('dragover', function (e) { if (!traeArchivo(e)) return; e.preventDefault(); zona.classList.add('over'); });
      zona.addEventListener('dragleave', function () { zona.classList.remove('over'); });
      zona.addEventListener('drop', function (e) {
        if (!traeArchivo(e)) return;
        e.preventDefault();
        zona.classList.remove('over');
        var f0 = e.dataTransfer && e.dataTransfer.files && e.dataTransfer.files[0];
        if (f0) elegirImagen(f0);
      });
      caja.appendChild(zona);
    }
    if (errorImagen) {
      var err = el('div', 'serr', errorImagen);
      err.setAttribute('role', 'alert');
      caja.appendChild(err);
    }
    var empezar = boton('primary', subiendo ? T.imageUploading : T.imageStart + ' →', empezarConImagen);
    empezar.disabled = !imagen || subiendo;
    caja.appendChild(empezar);
    ui.image.appendChild(caja);
  }

  function elegirImagen(archivo) {
    errorImagen = null;
    soltarImagen();
    if (!/^image\//.test(archivo.type || '')) errorImagen = T.imageBad;
    else imagen = { archivo: archivo, url: URL.createObjectURL(archivo) };
    pintarPasoImagen();
  }

  function soltarImagen() {
    if (imagen && imagen.url) URL.revokeObjectURL(imagen.url);
    imagen = null;
  }

  /**
   * Crea el diseño, le sube la imagen (reducida a JPG, como la foto del
   * espacio) y abre el planificador. El diseño se recuerda en este navegador
   * solo cuando la imagen quedó arriba: si algo falla, sigue en este paso.
   */
  function empezarConImagen() {
    if (!imagen || subiendo) return;
    subiendo = true;
    errorImagen = null;
    pintarPasoImagen();
    var archivo = imagen.archivo;
    var sesion = local.session ? Promise.resolve({ ok: true }) : pedir('POST', '/sessions', {}).then(function (res) {
      if (res.ok) local.session = res.data.session;
      return res;
    });
    sesion.then(function (res) {
      if (!res.ok) return res;
      return comprimir(archivo).then(function (data) {
        return pedir('POST', ruta('/photo'), { data: data, name: archivo.name });
      }, function () {
        return { ok: false, status: 0, data: { message: T.imageBad } };
      });
    }).then(function (res) {
      subiendo = false;
      if (!res.ok) {
        // El diseño venció entre un paso y otro: el próximo intento crea otro.
        if (res.status === 404) local.session = null;
        errorImagen = motivo(res);
        pintarPasoImagen();
        return;
      }
      estado = res.data;
      local.mode = 'image';
      pasoImagen = false;
      soltarImagen();
      guardar();
      mostrar();
      pintar();
    });
  }

  // ── el paso del catálogo ────────────────────────────────────────────────
  /**
   * Muestra el catálogo a todo el ancho para marcar los productos con los que se
   * empieza o, con `agregar`, para sumar otros a los que ya compara en su diseño.
   */
  function abrirVitrina(agregar) {
    pasoCatalogo = true;
    vitrina.agregando = !!agregar;
    if (agregar) vitrina.marcados = vistos().slice();
    vitrina.error = null;
    vitrina.tope = false;
    cargarTodos();
    armarVitrina();
    mostrar();
    pintarVitrina();
    // El teléfono puede venir desplazado hasta la última tarjeta del inicio.
    if (ui.vitrina.scrollIntoView) ui.vitrina.scrollIntoView({ block: 'nearest' });
    ui.vitTitulo.focus({ preventScroll: true });
  }

  /** Lo que no cambia al filtrar: título, buscador, categorías y la barra de abajo. Se arma una vez. */
  function armarVitrina() {
    if (ui.vitLista) return;
    var cab = el('div', 'vit-cab');
    var tx = el('div', 'tx');
    tx.appendChild(botonLibre('back', '← ' + T.back, function () {
      if (vitrina.abriendo) return;
      if (vitrina.agregando) { volverAlDiseno(); return; }
      pasoCatalogo = false;
      mostrar();
      var tarjetaCat = ui.start.querySelector('[data-mode="catalog"]');
      if (tarjetaCat) tarjetaCat.focus();
    }));
    ui.vitTitulo = el('h3', null, maxVistos() > 1 ? f(T.pickTitleN, { n: maxVistos() }) : T.pickTitle);
    ui.vitTitulo.tabIndex = -1;
    tx.appendChild(ui.vitTitulo);
    tx.appendChild(el('p', 'sub', maxVistos() > 1 ? T.pickHintN : T.pickHint));
    cab.appendChild(tx);
    ui.buscaVit = crearBuscador(function () { pintarVitrina(); });
    cab.appendChild(ui.buscaVit.caja);

    var cuerpo = el('div', 'vit-cuerpo');
    ui.vitCats = el('nav', 'vit-cats');
    ui.vitCats.setAttribute('aria-label', T.pickCats);
    ui.vitCats.appendChild(el('span', 'lbl', T.pickCats));
    var cats = config.categories || [];
    // Con una sola categoría, «todo el catálogo» y ella serían lo mismo.
    [{ id: null, name: T.pickAll }].concat(cats.length > 1 ? cats : []).forEach(function (c) {
      var b = botonLibre('vcat', null, function () {
        vitrina.cat = c.id;
        ui.buscaVit.input.value = '';
        pintarVitrina();
      });
      b.appendChild(el('span', null, c.name));
      b.appendChild(el('i'));
      b.vitCat = c.id;
      ui.vitCats.appendChild(b);
    });
    ui.vitLista = el('div', 'vit-lista');
    cuerpo.appendChild(ui.vitCats);
    cuerpo.appendChild(ui.vitLista);

    var pie = el('div', 'vit-pie');
    ui.vitSel = el('div', 'vit-sel');
    ui.vitSel.setAttribute('aria-live', 'polite');
    ui.vitTope = el('p', 'vit-tope');
    ui.vitTope.setAttribute('role', 'status');
    ui.vitSig = botonLibre('primary', null, function () { if (vitrina.agregando) aplicarMarcados(); else empezarConCatalogo(); });
    pie.appendChild(ui.vitTope);
    pie.appendChild(ui.vitSel);
    pie.appendChild(ui.vitSig);

    ui.vitrina.appendChild(cab);
    ui.vitrina.appendChild(cuerpo);
    ui.vitrina.appendChild(pie);
  }

  /** Las categorías con su cantidad, los productos que tocan (todo, una categoría o lo buscado) y la barra. */
  function pintarVitrina() {
    if (!pasoCatalogo || !ui.vitLista) return;
    var cats = config.categories || [];
    var texto = ui.buscaVit.input.value;
    var ts = terminosBusca(texto);
    [].forEach.call(ui.vitCats.querySelectorAll('.vcat'), function (b) {
      var ps = b.vitCat == null ? null : productos[b.vitCat];
      var listas = cats.every(function (c) { return !!productos[c.id]; });
      var on = !ts.length && b.vitCat === vitrina.cat;
      b.classList.toggle('on', on);
      b.setAttribute('aria-pressed', on ? 'true' : 'false');
      // Una categoría que no tiene productos no se ofrece.
      b.hidden = !!ps && !ps.length;
      b.lastChild.textContent = ps ? ps.length : b.vitCat == null && listas ? productosCargados().length : '';
    });

    // Otra vista (categoría o búsqueda) empieza arriba; la misma, donde iba.
    var vista = ts.length ? 'q:' + ts.join(' ') : 'c:' + vitrina.cat;
    var arriba = vista === vitrina.vista ? ui.vitLista.scrollTop : 0;
    vitrina.vista = vista;
    ui.vitLista.textContent = '';
    var faltan = cats.some(function (c) { return !productos[c.id] && !fallos[c.id]; });
    if (ts.length) {
      var hallados = buscar(ts, productosCargados()).map(function (x) { return x.p; });
      if (hallados.length) seccionVitrina(f(T.pickResults, { q: texto.trim() }), hallados);
      else if (faltan) siluetas(null);
      else ui.vitLista.appendChild(el('p', 'vaviso', f(T.catNone, { q: texto.trim() })));
    } else {
      // Un producto en dos categorías (una dentro de otra) sale una sola vez en «todo el catálogo».
      var vistos = {}, alguno = false;
      cats.forEach(function (c) {
        if (vitrina.cat != null && vitrina.cat !== c.id) return;
        if (fallos[c.id]) { alguno = true; falloVitrina(c); return; }
        if (!productos[c.id]) { alguno = true; siluetas(c.name); return; }
        var ps = productos[c.id].filter(function (p) { if (vistos[p.id]) return false; vistos[p.id] = true; return true; });
        if (ps.length) { alguno = true; seccionVitrina(c.name, ps); }
      });
      if (!alguno) ui.vitLista.appendChild(el('p', 'vaviso', T.noProducts));
    }
    ui.vitLista.scrollTop = arriba;
    pintarMarcados();
  }

  function seccionVitrina(titulo, ps) {
    var sec = el('section', 'vsec');
    var h = el('h4', null, titulo);
    h.appendChild(el('i', null, String(ps.length)));
    sec.appendChild(h);
    var g = el('div', 'vgrid');
    ps.forEach(function (p) { g.appendChild(ficha(p)); });
    sec.appendChild(g);
    ui.vitLista.appendChild(sec);
  }

  /** Una categoría que todavía carga (o la búsqueda, mientras faltan productos). */
  function siluetas(titulo) {
    var sec = el('section', 'vsec');
    sec.setAttribute('aria-busy', 'true');
    sec.appendChild(el('h4', null, titulo || T.loadingProducts));
    var g = el('div', 'vgrid');
    for (var i = 0; i < 4; i++) g.appendChild(el('div', 'fsil'));
    sec.appendChild(g);
    ui.vitLista.appendChild(sec);
  }

  function falloVitrina(c) {
    var sec = el('section', 'vsec');
    sec.appendChild(el('h4', null, c.name));
    var a = el('div', 'vaviso');
    a.appendChild(el('span', null, fallos[c.id]));
    a.appendChild(botonLibre('rbtn', T.retry, function () { fallos[c.id] = null; cargarProductos(c.id); pintarVitrina(); }));
    sec.appendChild(a);
    ui.vitLista.appendChild(sec);
  }

  /** La foto completa de un producto: la lista trae la miniatura, muy chica para una tarjeta grande. */
  function rutaCompleta(p) { return p.image.replace('size=thumb&', ''); }
  function fotoCompleta(p) { return url(rutaCompleta(p)); }

  /** La tarjeta grande de un producto: foto, nombre, resumen y precio de referencia. */
  function ficha(p) {
    if (vitrina.fichas[p.id]) return vitrina.fichas[p.id];
    var caja = el('div', 'ficha');
    var b = botonLibre('fp', null, function () {
      marcar(p);
    });
    var foto = el('span', 'ff');
    if (p.image) {
      var img = el('img');
      img.loading = 'lazy';
      img.decoding = 'async';
      img.alt = '';
      // Sin foto (o si no carga) queda el fondo, sin el ícono de imagen rota.
      img.addEventListener('error', function () { img.remove(); });
      img.src = fotoCompleta(p);
      foto.appendChild(img);
    }
    b.appendChild(foto);
    var tx = el('span', 'ft');
    tx.appendChild(el('b', null, p.name));
    if (p.summary) tx.appendChild(el('small', null, p.summary));
    tx.appendChild(el('span', 'fpr' + (p.price == null ? ' tbd' : ''), precioLista(p)));
    b.appendChild(tx);
    caja.appendChild(b);
    var marca = el('span', 'fk');
    marca.innerHTML = ICONOS.check;
    caja.appendChild(marca);
    if (p.image) {
      var z = botonLibre('fz', '⤢', function () { abrirVisor(fotoCompleta(p), p.name, z); });
      z.title = T.viewFull;
      z.setAttribute('aria-label', f(T.pickZoom, { p: p.name }));
      caja.appendChild(z);
    }
    vitrina.fichas[p.id] = caja;
    return caja;
  }

  function estaMarcado(p) { return vitrina.marcados.some(function (m) { return m.id === p.id; }); }

  /** Tocó una tarjeta (o la × de la barra): la marca o la desmarca. Lleno, avisa; si solo cabe uno, lo cambia. */
  function marcar(p) {
    if (vitrina.abriendo) return;
    vitrina.error = null;
    vitrina.tope = false;
    if (estaMarcado(p)) vitrina.marcados = vitrina.marcados.filter(function (m) { return m.id !== p.id; });
    else if (maxVistos() === 1) vitrina.marcados = [p];
    else if (vitrina.marcados.length < maxVistos()) vitrina.marcados.push(p);
    else vitrina.tope = true;
    pintarMarcados();
  }

  /** Marca las tarjetas y pinta la barra de abajo, sin tocar el resto de la lista. */
  function pintarMarcados() {
    var ms = vitrina.marcados, max = maxVistos();
    var ids = {};
    ms.forEach(function (m) { ids[m.id] = true; });
    for (var id in vitrina.fichas) {
      if (!vitrina.fichas.hasOwnProperty(id)) continue;
      vitrina.fichas[id].classList.toggle('on', !!ids[id]);
      vitrina.fichas[id].firstChild.setAttribute('aria-pressed', ids[id] ? 'true' : 'false');
    }
    ui.vitTope.hidden = !vitrina.tope;
    ui.vitTope.textContent = vitrina.tope ? f(T.pickMax, { n: max }) : '';
    ui.vitSel.textContent = '';
    if (vitrina.error) ui.vitSel.appendChild(el('div', 'serr', vitrina.error));
    else if (!ms.length) ui.vitSel.appendChild(el('span', null, max > 1 ? f(T.pickNoneN, { n: max }) : T.pickNone));
    else {
      ms.forEach(function (m) {
        var caja = el('span', 'vmini');
        caja.appendChild(miniatura(m));
        var x = botonLibre('x', '×', function () { marcar(m); ui.vitSig.focus(); });
        x.title = f(T.pickRemove, { p: m.name });
        x.setAttribute('aria-label', x.title);
        x.disabled = vitrina.abriendo;
        caja.appendChild(x);
        ui.vitSel.appendChild(caja);
      });
      var uno = ms.length === 1 ? ms[0] : null;
      var st = el('span', 'st' + (uno ? '' : ' varios'));
      st.appendChild(el('b', null, uno ? uno.name : f(T.pickCount, { u: ms.length, n: max })));
      st.appendChild(el('small', null, uno ? precioLista(uno) : T.pickLater));
      ui.vitSel.appendChild(st);
    }
    ui.vitSig.textContent = vitrina.abriendo ? T.pickOpening : vitrina.agregando ? T.pickDone : T.pickNext + ' →';
    ui.vitSig.disabled = !ms.length || vitrina.abriendo;
  }

  /** La foto chica de un producto, o su fondo si no tiene (o si no carga). */
  function miniatura(p) {
    var ph = el('span', 'ph');
    if (!p.image) return ph;
    var img = el('img');
    img.alt = '';
    img.decoding = 'async';
    img.addEventListener('error', function () { if (img.parentNode) img.parentNode.replaceChild(ph, img); });
    img.src = url(p.image);
    return img;
  }

  /**
   * Siguiente: crea el diseño y abre el planificador de siempre. Con un producto,
   * ya elegido: con chat se lo cuenta a Tino («Me interesa: …»), como al elegirlo
   * desde el cajón. Con varios, queda elegido el primero y cambia con las
   * miniaturas (ver elegirVisto). Si algo falla, sigue en este paso.
   */
  function empezarConCatalogo() {
    var ms = vitrina.marcados;
    if (!ms.length || vitrina.abriendo) return;
    var p = ms[0], uno = ms.length === 1;
    vitrina.abriendo = true;
    vitrina.error = null;
    vitrina.tope = false;
    pintarMarcados();
    var cuerpo = { projectType: p.type };
    if (maxVistos() > 1) cuerpo.compare = ms.map(function (m) { return m.type; });
    var sesion = local.session ? Promise.resolve({ ok: true }) : pedir('POST', '/sessions', {}).then(function (res) {
      if (res.ok) local.session = res.data.session;
      return res;
    });
    sesion.then(function (res) {
      return res.ok ? pedir('POST', ruta('/update'), cuerpo) : res;
    }).then(function (res) {
      vitrina.abriendo = false;
      if (!res.ok) {
        // El diseño venció entre un paso y otro: el próximo intento crea otro.
        if (res.status === 404) local.session = null;
        vitrina.error = motivo(res);
        pintarMarcados();
        return;
      }
      estado = res.data;
      local.mode = 'catalog';
      local.cat = local.catVivo = categoriaDe(p);
      local.prod = resumen(p);
      local.vistos = ms.map(resumen);
      local.viendo = null;
      // Ya eligió: el cajón empieza cerrado y sale con la pestaña de la izquierda.
      local.catalogo = null;
      local.catAbierto = false;
      pasoCatalogo = false;
      vitrina.marcados = [];
      guardar();
      mostrar();
      pintar();
      if (config.chat && uno) enviar(f(T.pickMsg, { p: p.name }));
    });
  }

  // ── comparar productos ──────────────────────────────────────────────────
  /**
   * El visitante aparta hasta config.compareMax productos (lo dice la consola)
   * para verlos uno por uno (local.vistos). El que está en pantalla es el elegido
   * (estado.projectType): con él se arman las medidas, la propuesta y el render, y
   * se cambia con un clic en su miniatura. local.ultimas: la propuesta en que iba
   * cada uno. local.viendo: con la foto de su espacio, el producto cuya foto del
   * catálogo se ve en vez de ella (al tocar su miniatura).
   */
  function maxVistos() { return Math.max(1, Number(config.compareMax) || 1); }

  function comparando() { return !!ui.comp && local.mode === 'catalog' && maxVistos() > 1 && (config.categories || []).length > 0; }

  /** Lo que se guarda de un producto: para pintarlo tras recargar la página sin volver a pedir la lista. */
  function resumen(p) {
    return { id: p.id, type: p.type, name: p.name, unit: p.unit, image: p.image, price: p.price, summary: p.summary };
  }

  function productoPorTipo(t) {
    for (var id in productos) {
      if (!productos.hasOwnProperty(id)) continue;
      for (var i = 0; i < productos[id].length; i++) if (productos[id][i].type === t) return productos[id][i];
    }
    return null;
  }

  /** Los apartados; con la lista ya cargada, su precio y su foto de ahora. */
  function vistos() {
    return (local.vistos || []).map(function (v) { return productoPorTipo(v.type) || v; });
  }

  function apartado(t) {
    var vs = vistos();
    for (var i = 0; i < vs.length; i++) if (vs[i].type === t) return vs[i];
    return null;
  }

  /**
   * Tras cada respuesta: el elegido siempre está entre los apartados (Tino o el
   * cajón pueden elegir otro; si ya no cabe, toma el lugar del elegido anterior)
   * y se recuerda en cuál de sus propuestas va, para volver a ella.
   */
  function ponerAlDia() {
    if (!comparando() || !estado) return;
    var t = estado.projectType || null, max = maxVistos();
    var lista = local.vistos || [], antes = JSON.stringify([lista, local.viendo, local.elegido, local.propuesta, local.ultimas]);
    var cambio = false;
    // La empresa bajó el máximo desde la última vez: el elegido se queda.
    if (lista.length > max) {
      lista = lista.filter(function (v) { return v.type === t; }).concat(lista.filter(function (v) { return v.type !== t; })).slice(0, max);
      cambio = true;
    }
    if (t && /^p\d+$/.test(t) && !lista.some(function (v) { return v.type === t; })) {
      var p = productoElegido();
      if (!p) cargarTodos();
      else {
        var i = -1;
        lista = lista.slice();
        lista.forEach(function (v, k) { if (v.type === local.elegido) i = k; });
        if (lista.length < max) lista.push(resumen(p));
        else lista[i < 0 ? max - 1 : i] = resumen(p);
        cambio = true;
      }
    }
    if (t !== (local.elegido || null) || (estado.activeOption || null) !== (local.propuesta || null)) local.viendo = null;
    local.vistos = lista;
    local.elegido = t;
    local.propuesta = estado.activeOption || null;
    if (t && local.propuesta) {
      local.ultimas = Object.assign({}, local.ultimas);
      local.ultimas[t] = local.propuesta;
    }
    if (JSON.stringify([local.vistos, local.viendo, local.elegido, local.propuesta, local.ultimas]) !== antes) guardar();
    if (cambio) avisarVistos();
  }

  /** Tino sabe cuáles compara. No cambia nada en pantalla: si falla, se manda con el siguiente cambio. */
  function avisarVistos() {
    if (!local.session) return;
    pedir('POST', ruta('/update'), { compare: (local.vistos || []).map(function (v) { return v.type; }) });
  }

  /** Las miniaturas de los apartados: un clic elige; también se quitan (×) y se agregan otros. */
  function pintarComparar() {
    if (!ui.comp) return;
    var si = comparando();
    ui.comp.hidden = !si;
    ui.center.classList.toggle('con-comp', si);
    // Al repintar (respondió Tino, llegó un render) el foco sigue en el mismo botón.
    var foco = ui.comp.contains(root.activeElement) ? root.activeElement.getAttribute('data-foco') : null;
    ui.comp.textContent = '';
    if (!si) return;
    var vs = vistos();
    var fila = el('div', 'minis');
    vs.forEach(function (p) {
      var elegido = p.type === estado.projectType;
      var caja = el('div', 'mini' + (elegido ? ' on' : ''));
      var ver = botonLibre('ver', null, function () { elegirVisto(p); });
      ver.title = p.name;
      ver.setAttribute('aria-label', elegido ? p.name + ' · ' + T.cmpChosen : f(T.cmpSee, { p: p.name }));
      ver.setAttribute('aria-pressed', elegido ? 'true' : 'false');
      // Cambiar de producto cambia el diseño en el servidor: espera a que termine lo que está en curso
      // (si lo que está en curso es otro cambio de producto, no: ver elegirVisto).
      ver.disabled = ocupado && !elegido && !eligiendo;
      ver.setAttribute('data-foco', 'ver:' + p.type);
      if (p.image) ver.appendChild(miniatura(p));
      caja.appendChild(ver);
      if (elegido) {
        var ok = el('span', 'ok');
        ok.innerHTML = ICONOS.check;
        ok.title = T.cmpChosen;
        caja.appendChild(ok);
      }
      var x = botonLibre('x', '×', function () { quitarVisto(p, x); });
      x.title = f(T.pickRemove, { p: p.name });
      x.setAttribute('aria-label', x.title);
      x.setAttribute('data-foco', 'x:' + p.type);
      // Quitar el elegido también cambia el diseño: espera igual.
      x.disabled = elegido && ocupado;
      caja.appendChild(x);
      fila.appendChild(caja);
    });
    if (vs.length < maxVistos()) {
      var mas = boton('mas', null, function () { abrirVitrina(true); });
      mas.appendChild(el('i', null, '+'));
      mas.appendChild(el('span', null, T.cmpAdd));
      mas.title = T.cmpAddLong;
      mas.setAttribute('aria-label', T.cmpAddLong);
      mas.setAttribute('data-foco', 'mas');
      mas.disabled = ocupado;
      fila.appendChild(mas);
    }
    ui.comp.appendChild(fila);
    // Sin escenario: la ficha del elegido, mientras no tenga propuesta.
    var v = !ui.render && vs.length > 1 && !activa() ? productoElegido() : null;
    if (v) {
      var tarj = el('div', 'visto');
      if (v.image) {
        var vf = el('img', 'vf');
        vf.src = fotoCompleta(v);
        vf.alt = v.name;
        vf.addEventListener('error', function () { vf.remove(); tarj.classList.remove('con-foto'); });
        vf.addEventListener('click', function () { abrirVisor(vf.src, v.name, null); });
        tarj.classList.add('con-foto');
        tarj.appendChild(vf);
      }
      tarj.appendChild(el('b', null, v.name));
      tarj.appendChild(el('span', 'fpr' + (v.price == null ? ' tbd' : ''), precioLista(v)));
      if (v.summary) tarj.appendChild(el('small', null, v.summary));
      ui.comp.appendChild(tarj);
    }
    if (foco) enfocarComparar(foco);
  }

  function enfocarComparar(clave) {
    var n = ui.comp.querySelector('[data-foco="' + clave + '"]') || ui.comp.querySelector('.mini .ver') || ui.comp.querySelector('.mas');
    if (n) n.focus({ preventScroll: true });
  }

  /** El cambio de producto que se está guardando ({luego}: el que tocó mientras tanto), o null. */
  var eligiendo = null;

  /**
   * Un clic en la miniatura: ese producto queda elegido y en pantalla, en la
   * propuesta en que iba o, si aún no tiene, con su foto del catálogo. Pasar de
   * uno a otro es comparar, así que no le escribe a Tino: no gasta una respuesta
   * ni hay que esperarla (con su siguiente mensaje, él ya sabe cuál tiene en
   * pantalla). `lista`: los apartados, si cambiaron al agregar o quitar.
   */
  function elegirVisto(p, lista) {
    // Tocó otra mientras se guardaba la anterior: al terminar, sigue con la última que tocó.
    if (eligiendo && !lista) { eligiendo.luego = p; return; }
    if (ocupado || !estado) return;
    if (!lista && p.type === estado.projectType) {
      // Es el que ya ve: si estaba viendo su foto del catálogo, vuelve a la de su espacio.
      if (local.viendo) { local.viendo = null; guardar(); pintar(); }
      return;
    }
    var previo = { estado: estado, vistos: local.vistos, prod: local.prod, viendo: local.viendo };
    var suyas = estado.options.filter(function (o) { return o.projectType === p.type; }).map(function (o) { return o.letter; });
    var iba = (local.ultimas || {})[p.type];
    var letra = suyas.indexOf(iba) >= 0 ? iba : suyas[suyas.length - 1] || null;
    function poner(d) {
      estado = d;
      local.elegido = d.projectType || null;
      local.propuesta = d.activeOption || null;
      local.viendo = d.photo ? p.type : null;
      guardar();
    }
    if (lista) local.vistos = lista;
    local.prod = resumen(p);
    // Se ve ya; la respuesta del servidor (que consulta el producto en el ERP) lo confirma.
    poner(Object.assign({}, estado, { projectType: p.type, activeOption: letra, marks: null }));
    var turno = eligiendo = { luego: null };
    ocupar(true);
    var cuerpo = { projectType: p.type };
    if (lista) cuerpo.compare = lista.map(function (v) { return v.type; });
    (letra ? pedir('POST', ruta('/options/' + encodeURIComponent(letra) + '/activate')) : pedir('POST', ruta('/update'), cuerpo)).then(function (res) {
      if (!res.ok) {
        estado = previo.estado;
        local.vistos = previo.vistos;
        local.prod = previo.prod;
        local.viendo = previo.viendo;
        local.elegido = estado.projectType || null;
        local.propuesta = estado.activeOption || null;
        guardar();
      }
      aplicar(res, function (d) {
        poner(d);
        contarElegido(p);
        if (letra && lista) avisarVistos();
      });
      eligiendo = null;
      if (turno.luego && turno.luego.type !== estado.projectType) elegirVisto(turno.luego);
    });
  }

  /** Sin propuesta aún, el chat dice cómo seguir con el producto que eligió. Uno a la vez: el del anterior se reemplaza. */
  function contarElegido(p) {
    // Los botones de respuesta eran sobre el otro producto.
    local.replies = [];
    var ms = local.messages;
    if (ms.length && ms[ms.length - 1].elegido) ms.pop();
    // Sin mensajes, el saludo ya nombra al que está en pantalla.
    if (ms.length && config.chat && !activa()) {
      ms.push({ from: 'bot', elegido: true, text: f(puedeMarcar() && p.image && !estado.photo ? T.cmpNowDraw : T.cmpNow, { p: p.name }) });
    }
    guardar();
  }

  /** Con productos apartados siempre hay uno elegido: al retomar un diseño que no lo tenía (o que venció), el primero. */
  function retomarElegido() {
    if (comparando() && estado && !estado.projectType && vistos().length) elegirVisto(vistos()[0], local.vistos);
  }

  /** La × de una miniatura. Si es el elegido, sigue el primero de los que quedan; si ya tiene propuesta, se confirma: deja de verse. */
  function quitarVisto(p, origen) {
    var resto = (local.vistos || []).filter(function (v) { return v.type !== p.type; });
    if (p.type !== estado.projectType) {
      local.vistos = resto;
      guardar();
      pintar();
      avisarVistos();
      enfocarComparar('');
      return;
    }
    if (ocupado) return;
    var quitar = function () {
      if (!resto.length) { soltarElegido(); return; }
      elegirVisto(resto[0], resto);
      enfocarComparar('');
    };
    if (!activa()) { quitar(); return; }
    confirmar(f(T.cmpDropTitle, { p: p.name }), T.cmpDropBody, T.cmpDropYes, quitar, { icono: ICONOS.basura, origen: origen });
  }

  /** Quitó el único que quedaba: el diseño se queda sin producto. */
  function soltarElegido() {
    ocupar(true);
    pedir('POST', ruta('/update'), { clearProject: true, compare: [] }).then(function (res) {
      aplicar(res, function (d) {
        estado = d;
        local.vistos = [];
        local.prod = null;
        // Los botones de respuesta eran sobre ese producto.
        local.replies = [];
        guardar();
      });
      enfocarComparar('');
    });
  }

  function volverAlDiseno() {
    pasoCatalogo = false;
    vitrina.agregando = false;
    vitrina.marcados = [];
    mostrar();
    pintar();
    enfocarComparar('mas');
  }

  /** «Listo» tras abrir el catálogo desde el diseño: los marcados son los que compara ahora. */
  function aplicarMarcados() {
    if (!vitrina.marcados.length || ocupado) return;
    var lista = vitrina.marcados.map(resumen);
    // Sigue con el primero que agregó; si quitó el que tenía sin agregar otro, con el primero de los que quedan.
    var nuevo = lista.filter(function (v) { return !apartado(v.type); })[0];
    var elegido = estado.projectType && apartado(estado.projectType);
    var fuera = !!elegido && !lista.some(function (v) { return v.type === elegido.type; });
    var otro = nuevo || (fuera ? lista[0] : null);
    if (!otro) {
      local.vistos = lista;
      guardar();
      volverAlDiseno();
      avisarVistos();
      return;
    }
    var seguir = function () { volverAlDiseno(); elegirVisto(otro, lista); };
    if (!fuera || !activa()) { seguir(); return; }
    confirmar(f(T.cmpDropTitle, { p: elegido.name }), T.cmpDropBody, T.cmpDropYes, seguir, { icono: ICONOS.basura, origen: ui.vitSig });
  }

  function activa() {
    if (!estado) return null;
    // Sin ninguna activa (quitó el producto o eligió otro que aún no tiene propuesta), ninguna se ve.
    var l = estado.activeOption;
    for (var i = 0; i < estado.options.length; i++) if (estado.options[i].letter === l) return estado.options[i];
    return null;
  }

  function textoEstado(o) {
    var b = o.budget || {};
    if (b.status === 'fits') return f(T.fits, { m: dinero(b.remaining) });
    if (b.status === 'tight') return T.tight;
    if (b.status === 'over') return f(T.over, { m: dinero(b.excess) });
    if (b.status === 'review') return T.review;
    return '';
  }

  function pintar() {
    if (!estado) return;
    ponerAlDia();
    pintarPresupuesto();
    pintarTipos();
    pintarPildora();
    acompanar();
    pintarConversacion();
    pintarMedidas();
    pintarCambios();
    pintarFoto();
    pintarRender();
    pintarComparar();
    pintarContacto();
    pintarCatalogoVivo();
    // Al final, con todo pintado (los cambios rápidos achican el chat): al último mensaje.
    ui.log.scrollTop = ui.log.scrollHeight;
    desvanecer();
    seguirRenders();
    var u = estado.renders || {};
    // Tope por diseño (la sesión), del playbook del agente: como las imágenes por cotización.
    var guardado = f(T.kept, { n: config.retentionDays || 7 });
    // A mitad de frase va en minúscula: «0 de 2 renders de este diseño · tus diseños…».
    ui.kept.textContent = ui.render && u.max > 0
      ? f(T.renders, { u: u.used || 0, n: u.max }) + ' · ' + guardado.charAt(0).toLowerCase() + guardado.slice(1)
      : guardado;
  }

  // ── Tino acompaña la espera ─────────────────────────────────────────────
  /** La nubecita vacía: su cuerpo y dónde va el texto. */
  function nube() {
    var caja = el('span', 'nube');
    for (var k = 0; k < 6; k++) caja.appendChild(el('i'));
    var texto = el('span', 'nt');
    caja.appendChild(texto);
    return { caja: caja, texto: texto };
  }

  /** Lo que se está esperando: la respuesta de Tino, el render de lo que está en pantalla o nada. */
  function tipoEspera() {
    if (escribiendo) return 'mensaje';
    var o = estado && activa();
    return pidiendoRender || (o && o.render && o.render.status === 'pending') ? 'render' : null;
  }

  var espera = { tipo: null, reloj: null, frase: '', cola: [], desde: 0, aviso: false };

  /**
   * Mientras se espera, Tino va pensando en voz alta: primero dice qué hace y
   * luego se turnan las frases (las de la empresa o las de siempre), sin repetir
   * hasta que pasaron todas. Si tarda más de lo normal, lo dice. Se llama al
   * pintar: si la espera sigue siendo la misma, no se reinicia.
   */
  function acompanar() {
    var tipo = tipoEspera();
    if (tipo !== espera.tipo) {
      clearTimeout(espera.reloj);
      espera.tipo = tipo;
      if (tipo) {
        espera.cola = [];
        espera.desde = Date.now();
        espera.aviso = false;
        espera.frase = tipo === 'render' ? T.renderWait : T.thinkFirst;
        if (ui.pensando) ui.pensando.textContent = espera.frase;
        espera.reloj = setTimeout(otroPensamiento, PENSAR_MS);
      }
    }
    if (ui.espera) ui.espera.className = 'espera' + (tipo ? ' on en-' + tipo : '');
  }

  function otroPensamiento() {
    if (!espera.tipo) return;
    if (!espera.aviso && Date.now() - espera.desde > TARDA_MS[espera.tipo]) {
      espera.aviso = true;
      espera.frase = T.waitLong;
    } else {
      if (!espera.cola.length) {
        var suyas = espera.tipo === 'render' ? config.renderPhrases : config.thinkPhrases;
        var frases = suyas && suyas.length ? suyas : espera.tipo === 'render' ? T.renderPhrases : T.thinkPhrases;
        espera.cola = revolver(frases);
        // Que al dar la vuelta no salga dos veces seguidas la misma.
        if (espera.cola.length > 1 && espera.cola[0] === espera.frase) espera.cola.push(espera.cola.shift());
      }
      espera.frase = espera.cola.shift();
    }
    [ui.pensando, ui.pensandoChat].forEach(function (n) {
      if (!n || !n.isConnected) return;
      n.classList.add('cambia');
      setTimeout(function () { n.textContent = espera.frase; n.classList.remove('cambia'); }, 200);
    });
    espera.reloj = setTimeout(otroPensamiento, PENSAR_MS);
  }

  /** Una copia en otro orden (al azar). */
  function revolver(lista) {
    var a = lista.slice();
    for (var i = a.length - 1; i > 0; i--) {
      var j = Math.floor(Math.random() * (i + 1)), x = a[i];
      a[i] = a[j];
      a[j] = x;
    }
    return a;
  }

  function url(ruta) { return BASE + ruta; }

  function pintarFoto() {
    if (ui.clip) ui.clip.disabled = ocupado;
    if (ui.tray) {
      // Con chat: la foto adjunta, como un adjunto del mensaje.
      ui.tray.textContent = '';
      ui.tray.className = 'tray' + (estado.photo ? ' on' : '');
      if (!estado.photo) return;
      // Clic en la miniatura (o en su texto): la foto completa en el visor, como el render.
      var ver = el('button', 'ver');
      ver.type = 'button';
      ver.title = T.viewFull;
      var mini = el('img');
      mini.src = url(estado.photo.url);
      mini.alt = T.photo;
      ver.appendChild(mini);
      var dice = el('span');
      dice.appendChild(el('b', null, T.photo));
      dice.appendChild(el('small', null, pistaFoto()));
      ver.appendChild(dice);
      ver.addEventListener('click', function () { abrirVisor(mini.src, T.photo, ver); });
      ui.tray.appendChild(ver);
      var quitar = boton('x', '×', function () { if (!ocupado) quitarFoto(); });
      quitar.setAttribute('aria-label', T.photoRemove);
      quitar.disabled = ocupado;
      ui.tray.appendChild(quitar);
      return;
    }
    if (!ui.photo) return;
    ui.photo.textContent = '';
    ui.photo.appendChild(el('span', 'lbl', T.photo));
    var caja = boton('photo', null, function () { ui.file.click(); });
    caja.disabled = ocupado;
    if (estado.photo) {
      var img = el('img');
      img.src = url(estado.photo.url);
      img.alt = T.photo;
      // La miniatura abre la foto en el visor; el resto de la caja sigue sirviendo para cambiarla.
      img.className = 'ver';
      img.title = T.viewFull;
      img.addEventListener('click', function (e) { e.stopPropagation(); abrirVisor(img.src, T.photo, caja); });
      caja.appendChild(img);
      var txt = el('span');
      txt.appendChild(el('b', null, estado.photo.name || T.photo));
      txt.appendChild(el('small', null, pistaFoto()));
      caja.appendChild(txt);
      var x = el('span', 'x', '×');
      x.setAttribute('role', 'button');
      x.setAttribute('aria-label', T.photoRemove);
      x.addEventListener('click', function (e) { e.stopPropagation(); if (!ocupado) quitarFoto(); });
      caja.appendChild(x);
    } else {
      caja.appendChild(el('span', 'ph'));
      var t2 = el('span');
      t2.appendChild(el('b', null, T.photoAdd));
      t2.appendChild(el('small', null, pistaFoto()));
      caja.appendChild(t2);
    }
    ui.photo.appendChild(caja);
  }

  /**
   * La imagen del escenario mientras la propuesta no tiene su render: la última
   * que vio (la de antes de pedir otra o la de la propuesta de la que salió), la
   * foto de su espacio o la del catálogo. Es la que edita el siguiente render:
   * en cualquiera se puede marcar con el lápiz lo que cambiaría. La excepción es
   * tocar una miniatura con la foto de su espacio ya subida: se ve el producto,
   * pero el render sale en su espacio (`sinLapiz`).
   */
  function imagenDePartida(o) {
    if (o && o.previous) return { ruta: o.previous.url, tag: T.lastImage, alt: T.renderAlt, nombre: T.optionLabel + ' · ' + o.title };
    var p = productoElegido();
    if (p && p.image && (!estado.photo || local.viendo === p.type)) {
      return { ruta: rutaCompleta(p), tag: T.reference, alt: p.name, nombre: p.name, sinLapiz: !!estado.photo };
    }
    return estado.photo ? { ruta: estado.photo.url, tag: T.photo, alt: T.photo, nombre: T.photo } : null;
  }

  /** El render de la opción activa: listo, en camino, fallido o la imagen de la que va a salir. */
  function pintarRender() {
    if (!ui.render) return;
    var o = activa();
    var r = o && o.render;
    ui.render.textContent = '';
    ui.render.className = 'render' + (r && r.status === 'ready' && r.url ? '' : ' empty');
    ui.render.appendChild(ui.pill);
    if (!ui.pill.hidden) ui.render.classList.add('con-pildora');
    ui.render.appendChild(ui.capa);
    var ver = o ? botonVerRender(o) : null;
    // Con chat, el botón va debajo de donde se escribe (ahí se ve); sin chat, en el render.
    if (ui.rver) {
      ui.rver.textContent = '';
      if (ver) ui.rver.appendChild(ver);
      ver = null;
    }
    if (r && r.status === 'ready' && r.url) {
      var img = el('img');
      img.src = url(r.url);
      img.alt = T.renderAlt;
      ui.render.appendChild(img);
      ampliable(img, T.optionLabel + ' · ' + o.title);
      marcable(img, r.url);
      ui.render.appendChild(el('span', 'tag', T.illustrative));
      if (ver) { var acc1 = el('div', 'ract otra'); acc1.appendChild(ver); ui.render.appendChild(acc1); }
      return;
    }
    var de = imagenDePartida(o);
    if (de) {
      var enCamino = !!r && r.status === 'pending';
      ui.render.classList.remove('empty');
      var base = el('img');
      base.src = url(de.ruta);
      base.alt = de.alt;
      ui.render.appendChild(base);
      ui.render.appendChild(el('span', 'tag arriba', de.tag));
      ampliable(base, de.nombre);
      if (!de.sinLapiz) marcable(base, de.ruta, enCamino);
      if (enCamino && ui.espera) {
        // Tino lo cuenta flotando sobre la imagen; esto es para los lectores de pantalla.
        ui.render.appendChild(el('span', 'sr', T.renderWait));
      } else if (r && r.status !== 'ready') {
        var aviso2 = el('div', 'rwait');
        if (enCamino) aviso2.appendChild(el('div', 'spin'));
        aviso2.appendChild(el('b', null, enCamino ? T.renderWait : T.renderFail));
        if (enCamino) aviso2.appendChild(el('span', null, T.renderWaitHint));
        ui.render.appendChild(aviso2);
      }
      if (ver) { var acc = el('div', 'ract'); acc.appendChild(ver); ui.render.appendChild(acc); }
      return;
    }
    var caja = el('div', 'vacio');
    if (r && r.status === 'pending' && ui.espera) {
      caja = el('span', 'sr', T.renderWait);
    } else if (r && r.status === 'pending') {
      caja.appendChild(el('div', 'spin'));
      caja.appendChild(el('b', null, T.renderWait));
      caja.appendChild(el('span', null, T.renderWaitHint));
    } else {
      caja.appendChild(el('b', null, T.renderHere));
      var u = estado.renders || {};
      var sinQuedar = (u.max || 0) > 0 && (u.used || 0) >= u.max;
      caja.appendChild(el('span', null, !o ? T.renderHintFirst : r && r.status === 'failed' ? T.renderFail
        : sinQuedar ? f(T.renderNone, { n: u.max }) : T.renderHint));
      if (ver) { var fila = el('div'); fila.appendChild(ver); caja.appendChild(fila); }
    }
    ui.render.appendChild(caja);
  }

  /**
   * «Ver render» de la propuesta activa, «Reintentar» si falló u «Otra imagen»
   * si ya tiene uno (p. ej. para verla sobre la foto que subió después); nada
   * si va uno en camino o ya no quedan.
   */
  function botonVerRender(o) {
    var r = o.render, u = estado.renders || {};
    if (r && r.status === 'pending') return null;
    if ((u.max || 0) - (u.used || 0) <= 0) return null;
    var quedan = (u.max || 0) - (u.used || 0);
    // Otra imagen gasta uno más de los del diseño: que se vea cuántos quedan.
    // Con marcas que este render aplica, el botón lo dice.
    var conMarcas = !!(estado.marks && estado.marks.forActive);
    var texto = !r ? (conMarcas ? T.seeRenderMarks : T.seeRender) : r.status === 'failed' ? T.retry
      : f(conMarcas ? T.anotherRenderMarks : T.anotherRenderLeft, { n: quedan });
    var b = boton('rbtn', texto, function () { pedirRender(o.letter); });
    if (ui.rver) {
      b.innerHTML = ICONOS.image;
      b.appendChild(el('span', null, texto));
    }
    b.disabled = ocupado;
    return b;
  }

  // ── precio y medidas ────────────────────────────────────────────────
  /**
   * Una píldora con el precio y las medidas de lo que está en pantalla, y un
   * punto con el color del semáforo. Con propuesta: su total, sus medidas y
   * cómo queda contra el presupuesto. Sin propuesta: el precio de lista y las
   * medidas (las que escribió o las de la plantilla) del producto elegido.
   * Sin nada que mostrar, no aparece.
   */
  function pintarPildora() {
    var o = activa();
    var partes = [], estadoClase = '', titulo = '';
    if (o) {
      // Un cambio fuera de la plantilla no está en el total: que no parezca que «sobra».
      var pedido = (o.details || []).some(function (d) { return d.kind === 'request'; });
      partes.push(o.total != null ? dinero(o.total) + (pedido ? ' ' + T.pillRequest : '') : T.priceTbd);
      var m = medidasActuales(o);
      if (m) partes.push(m);
      var b = o.budget || {};
      estadoClase = b.status || (o.total == null ? 'review' : '');
      var corto = b.status === 'fits' ? f(T.pillFits, { m: dinero(b.remaining) })
        : b.status === 'tight' ? T.pillTight
        : b.status === 'over' ? f(T.pillOver, { m: dinero(b.excess) })
        : '';
      if (corto) partes.push(corto);
      titulo = textoEstado(o);
    } else {
      var p = productoElegido();
      if (p) partes.push(precioLista(p));
      var m2 = medidasActuales(null);
      if (m2) partes.push(m2);
    }
    ui.pill.textContent = '';
    ui.pill.hidden = !partes.length;
    if (!partes.length) return;
    ui.pill.title = titulo;
    ui.pill.appendChild(el('i', estadoClase || null));
    ui.pill.appendChild(el('span', null, partes.join(' · ')));
  }

  function medidasActuales(o) {
    if (o) {
      var dets = o.details || [];
      for (var i = 0; i < dets.length; i++) if (dets[i].kind === 'size') return dets[i].value;
      // Sin medidas (se vende por unidad o por área): la cantidad, con su nombre («Área: 12 m²», «Cantidad: 3»).
      for (var j = 0; j < dets.length; j++) if (dets[j].kind === 'quantity') return dets[j].label + ': ' + dets[j].value;
      return medidasAnotadas();
    }
    var tipo = estado.projectType;
    if (!tipo) return medidasAnotadas();
    var previas = local.medidas && local.medidas.type === tipo ? local.medidas : null;
    if (previas && previas.ancho && previas.profundidad) return numero(previas.ancho) + ' × ' + numero(previas.profundidad) + ' m';
    if (previas && previas.quantity) return T.qty + ': ' + numero(previas.quantity);
    return medidasDeTipo(tipo);
  }

  /** La pista de la foto: al empezar desde una imagen no es opcional, es el punto de partida. */
  function pistaFoto() { return local.mode === 'image' ? T.photoHintMain : T.photoHint; }

  /** «3 x 2», «3.5 × 2 metros», «2m x 8m x 2.4»: dos o tres números separados por x. */
  var DIMENSIONES = /(\d+(?:[.,]\d+)?)\s*(?:m(?:etros?)?\.?\s*)?[x×]\s*(\d+(?:[.,]\d+)?)(?:\s*(?:m(?:etros?)?\.?\s*)?[x×]\s*(\d+(?:[.,]\d+)?))?/i;
  /** Claves de nota que suelen traer las medidas: se revisan primero. */
  var CLAVE_MEDIDAS = /medid|espacio|tama|dimens|area|área/i;

  /**
   * Las medidas que Tino anotó como nota (un producto sin plantilla no las lleva
   * en la propuesta). La clave la elige él («medidas», «espacio»…): primero las
   * que suenan a medidas y, en cualquiera, lo que tenga forma de medidas.
   */
  function medidasAnotadas() {
    var notas = (estado.notes || []).slice().sort(function (a, b) {
      return (CLAVE_MEDIDAS.test(b.key || '') ? 1 : 0) - (CLAVE_MEDIDAS.test(a.key || '') ? 1 : 0);
    });
    for (var i = 0; i < notas.length; i++) {
      var d = String(notas[i].value || '').match(DIMENSIONES);
      if (d) return [d[1], d[2], d[3]].filter(Boolean).map(function (n) { return numero(parseFloat(n.replace(',', '.'))); }).join(' × ') + ' m';
    }
    for (var j = 0; j < notas.length; j++) if (/medid/i.test(notas[j].key || '') && notas[j].value) return notas[j].value;
    return null;
  }

  /** «4 × 3 × 2.4 m»: ancho × profundidad × alto por defecto de la plantilla (como el servidor). */
  function medidasDeTipo(codigo) {
    if (tipos[codigo] === undefined) { cargarTipo(codigo); return null; }
    var t = tipos[codigo];
    if (!t) return null;
    var partes = [], unidad = null;
    ['ancho', 'profundidad', 'alto'].forEach(function (k) {
      (t.params || []).forEach(function (pr) {
        if (pr.code === k && pr.default != null) { partes.push(numero(pr.default)); unidad = unidad || pr.unit; }
      });
    });
    return partes.length ? partes.join(' × ') + ' ' + (unidad || 'm') : null;
  }

  function cargarTipo(codigo) {
    if (pidiendoTipo[codigo]) return;
    pidiendoTipo[codigo] = true;
    pedir('GET', '/types/' + encodeURIComponent(codigo)).then(function (res) {
      pidiendoTipo[codigo] = false;
      // Sin plantilla o con error queda en null: no se vuelve a pedir.
      tipos[codigo] = res.ok ? res.data : null;
      if (estado) pintarPildora();
    });
  }

  function numero(v) { return String(Number(v)); }

  /** Clic en la imagen (o en ⤢) la abre completa en el visor, con zoom. */
  function ampliable(img, titulo) {
    ui.render.classList.add('zoomable');
    var b = el('button', 'expand', '⤢');
    b.type = 'button';
    b.title = T.viewFull;
    b.setAttribute('aria-label', T.viewFull);
    var abrir = function () { abrirVisor(img.src, titulo, b); };
    img.addEventListener('click', abrir);
    b.addEventListener('click', abrir);
    ui.render.appendChild(b);
  }

  var VISOR_CSS = [
    ':host{all:initial;font-family:inherit}',
    '.v{position:fixed;inset:0;z-index:2147483000;display:flex;flex-direction:column;background:rgba(17,14,11,.97);color:#fff;',
    'font-family:inherit;-webkit-font-smoothing:antialiased;animation:pl-in .18s ease-out}',
    '@keyframes pl-in{from{opacity:0}to{opacity:1}}',
    '.bar{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:12px 16px}',
    '.bar span{min-width:0;font-size:14px;opacity:.85;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}',
    '.tools{display:flex;gap:6px;flex:none}',
    '.tools button{height:40px;min-width:40px;padding:0 10px;border-radius:999px;border:1px solid rgba(255,255,255,.25);background:rgba(255,255,255,.08);',
    'color:#fff;font:inherit;font-size:18px;line-height:1;cursor:pointer}',
    '.tools button:hover{background:rgba(255,255,255,.18)}.tools button:focus-visible{outline:2px solid #fff;outline-offset:2px}',
    '.tools .pct{font-size:13px;min-width:62px}',
    '.stage{position:relative;flex:1;overflow:hidden;touch-action:none;cursor:zoom-in}',
    '.stage.z{cursor:grab}.stage.drag{cursor:grabbing}',
    '.stage img{position:absolute;left:50%;top:50%;max-width:none;max-height:none;transform-origin:center center;user-select:none;-webkit-user-drag:none;will-change:transform}',
    '.stage.anim img{transition:transform .2s ease-out}',
    '.hint{text-align:center;font-size:12px;opacity:.6;padding:6px 16px 14px}',
    '@media (max-width:600px){.bar span{display:none}.bar{justify-content:flex-end}.hint{display:none}}',
  ].join('');

  /**
   * La imagen completa sobre toda la página, con zoom (rueda, pellizco, doble
   * clic o los botones) y arrastre para moverse. Vive fuera del bloque, en su
   * propio Shadow DOM sobre el body: así no la recorta ni la mueve el sitio.
   */
  function abrirVisor(src, titulo, origen) {
    var cap = document.createElement('div');
    cap.setAttribute('data-stackline-planner-visor', '');
    cap.setAttribute('data-lenis-prevent', '');
    document.body.appendChild(cap);
    var sr = cap.attachShadow ? cap.attachShadow({ mode: 'open' }) : cap;
    var estilo = el('style'); estilo.textContent = VISOR_CSS; sr.appendChild(estilo);
    var v = el('div', 'v');
    v.setAttribute('role', 'dialog');
    v.setAttribute('aria-modal', 'true');
    v.setAttribute('aria-label', titulo || T.viewFull);
    var bar = el('div', 'bar');
    bar.appendChild(el('span', null, titulo || ''));
    var tools = el('div', 'tools');
    var botones = [];
    function boton2(texto, etiqueta, accion, cls) {
      var x = el('button', cls || null, texto);
      x.type = 'button';
      x.title = etiqueta;
      x.setAttribute('aria-label', etiqueta);
      x.addEventListener('click', accion);
      tools.appendChild(x);
      botones.push(x);
      return x;
    }
    var stage = el('div', 'stage');
    var img = el('img');
    img.alt = titulo || '';
    img.draggable = false;
    stage.appendChild(img);

    var s = 1, tx = 0, ty = 0, fw = 0, fh = 0, MAX = 6;
    boton2('−', T.zoomOut, function () { suave(); zoomEn(1 / 1.5, 0, 0); });
    var pct = boton2('100%', T.fit, function () { suave(); ajustar(); }, 'pct');
    boton2('+', T.zoomIn, function () { suave(); zoomEn(1.5, 0, 0); });
    var cerrarBtn = boton2('✕', T.close, cerrar);
    bar.appendChild(tools);
    v.appendChild(bar);
    v.appendChild(stage);
    v.appendChild(el('div', 'hint', T.zoomHint));
    sr.appendChild(v);
    var overflowPrevio = document.documentElement.style.overflow;
    document.documentElement.style.overflow = 'hidden';

    /** La imagen entera dentro de la pantalla (puede crecer); el zoom va encima. */
    function medir() {
      var W = Math.max(stage.clientWidth - 24, 50), H = Math.max(stage.clientHeight - 24, 50);
      var nw = img.naturalWidth || W, nh = img.naturalHeight || H;
      var k = Math.min(W / nw, H / nh);
      fw = nw * k; fh = nh * k;
      img.style.width = fw + 'px';
      img.style.height = fh + 'px';
      img.style.marginLeft = (-fw / 2) + 'px';
      img.style.marginTop = (-fh / 2) + 'px';
      aplicar();
    }
    /** No se puede arrastrar la imagen fuera de la vista. */
    function aplicar() {
      var mx = Math.max(0, (fw * s - stage.clientWidth) / 2), my = Math.max(0, (fh * s - stage.clientHeight) / 2);
      tx = Math.min(mx, Math.max(-mx, tx));
      ty = Math.min(my, Math.max(-my, ty));
      img.style.transform = 'translate(' + tx + 'px,' + ty + 'px) scale(' + s + ')';
      pct.textContent = Math.round(s * 100) + '%';
      stage.classList.toggle('z', s > 1.01);
    }
    /** Acerca o aleja manteniendo fijo el punto (px, py), medido desde el centro. */
    function zoomEn(factor, px, py) {
      var n = Math.min(MAX, Math.max(1, s * factor));
      tx = px - (px - tx) * n / s;
      ty = py - (py - ty) * n / s;
      s = n;
      aplicar();
    }
    function ajustar() { s = 1; tx = 0; ty = 0; aplicar(); }
    function suave() { stage.classList.add('anim'); setTimeout(function () { stage.classList.remove('anim'); }, 220); }
    function punto(x, y) { var r = stage.getBoundingClientRect(); return [x - r.left - r.width / 2, y - r.top - r.height / 2]; }
    function alternar(x, y) { suave(); if (s > 1.01) ajustar(); else { var c = punto(x, y); zoomEn(2.5, c[0], c[1]); } }

    stage.addEventListener('wheel', function (e) {
      e.preventDefault();
      var c = punto(e.clientX, e.clientY);
      zoomEn(Math.exp(-Math.max(-60, Math.min(60, e.deltaY)) * 0.004), c[0], c[1]);
    }, { passive: false });

    var punteros = {}, arrastre = null, pellizco = null, ultimoToque = 0, tocando = false;
    function distancia(a, b) { return Math.hypot(a[0] - b[0], a[1] - b[1]) || 1; }
    stage.addEventListener('pointerdown', function (e) {
      tocando = e.pointerType !== 'mouse';
      try { stage.setPointerCapture(e.pointerId); } catch (err) { /* sin captura */ }
      punteros[e.pointerId] = [e.clientX, e.clientY];
      var ids = Object.keys(punteros);
      if (ids.length === 2) {
        pellizco = { d: distancia(punteros[ids[0]], punteros[ids[1]]), s: s };
        arrastre = null;
      } else if (ids.length === 1) {
        arrastre = { x: e.clientX, y: e.clientY, tx: tx, ty: ty, movio: false };
        if (tocando) {
          // Doble toque: alterna entre ajustada y 2.5×.
          var ahora = Date.now();
          if (ahora - ultimoToque < 300) { alternar(e.clientX, e.clientY); arrastre = null; ultimoToque = 0; } else ultimoToque = ahora;
        }
      }
    });
    stage.addEventListener('pointermove', function (e) {
      if (!punteros[e.pointerId]) return;
      punteros[e.pointerId] = [e.clientX, e.clientY];
      var ids = Object.keys(punteros);
      if (pellizco && ids.length === 2) {
        var a = punteros[ids[0]], b = punteros[ids[1]];
        var c = punto((a[0] + b[0]) / 2, (a[1] + b[1]) / 2);
        zoomEn(pellizco.s * distancia(a, b) / pellizco.d / s, c[0], c[1]);
      } else if (arrastre) {
        var dx = e.clientX - arrastre.x, dy = e.clientY - arrastre.y;
        if (Math.abs(dx) + Math.abs(dy) > 3) arrastre.movio = true;
        if (s > 1.01) {
          tx = arrastre.tx + dx;
          ty = arrastre.ty + dy;
          stage.classList.add('drag');
          aplicar();
        }
      }
    });
    function soltar(e) {
      delete punteros[e.pointerId];
      if (Object.keys(punteros).length < 2) pellizco = null;
      if (!Object.keys(punteros).length) stage.classList.remove('drag');
    }
    stage.addEventListener('pointerup', function (e) {
      // Un clic suelto fuera de la imagen (sin zoom ni arrastre) cierra el visor.
      if (arrastre && !arrastre.movio && e.target === stage && s <= 1.01 && !tocando) { soltar(e); cerrar(); return; }
      soltar(e);
    });
    stage.addEventListener('pointercancel', soltar);
    stage.addEventListener('dblclick', function (e) { if (!tocando) alternar(e.clientX, e.clientY); });

    function tecla(e) {
      if (e.key === 'Escape') { e.preventDefault(); cerrar(); }
      else if (e.key === '+' || e.key === '=') { suave(); zoomEn(1.5, 0, 0); }
      else if (e.key === '-' || e.key === '_') { suave(); zoomEn(1 / 1.5, 0, 0); }
      else if (e.key === '0') { suave(); ajustar(); }
      else if (e.key === 'Tab') {
        // El foco no sale del visor mientras está abierto.
        var i = botones.indexOf(sr.activeElement);
        e.preventDefault();
        botones[(i + (e.shiftKey ? botones.length - 1 : 1) + botones.length) % botones.length].focus();
      }
    }
    document.addEventListener('keydown', tecla, true);
    window.addEventListener('resize', medir);
    img.addEventListener('load', medir);
    img.src = src;
    if (img.complete) medir();
    cerrarBtn.focus();

    function cerrar() {
      document.removeEventListener('keydown', tecla, true);
      window.removeEventListener('resize', medir);
      document.documentElement.style.overflow = overflowPrevio;
      if (cap.parentNode) cap.parentNode.removeChild(cap);
      // Vuelve el foco al botón que lo abrió, si sigue en pantalla.
      if (origen && origen.isConnected) try { origen.focus(); } catch (err) { /* nada */ }
    }
  }

  // ── marcas sobre la imagen ──────────────────────────────────────────────
  var SVGNS = 'http://www.w3.org/2000/svg';
  // El mismo rojo con que el servidor las dibuja para el render.
  var ROJO_MARCA = '#FF2D55';
  var MAX_MARCAS = 8, MAX_TRAZOS = 8, MAX_PUNTOS = 400, LARGO_MARCA = 200;

  function svgEl(tag, attrs) {
    var n = document.createElementNS(SVGNS, tag);
    for (var k in attrs) if (Object.prototype.hasOwnProperty.call(attrs, k)) n.setAttribute(k, attrs[k]);
    return n;
  }

  function trazosDe(m) { return [m.points || []].concat(m.more || []); }

  /**
   * Dibuja las marcas en un SVG cuyo viewBox es la imagen (nw × nh). `k` son
   * los px de pantalla por unidad: trazos y números miden lo mismo en pantalla
   * sea cual sea el tamaño de la imagen. En el editor, `resaltada` engrosa la
   * marca que se mira o edita y `pendiente` deja en blanco el número de la que
   * aún no dice qué cambiar. Una marca puede tener varios trazos (`more`): el
   * mismo cambio en varios lugares, todos con su número.
   */
  function trazarMarcas(svg, items, nw, nh, k) {
    while (svg.firstChild) svg.removeChild(svg.firstChild);
    var u = 1 / (k || 1), trazos = [];
    items.forEach(function (m, i) {
      trazosDe(m).forEach(function (pts) { trazos.push({ n: m.n || i + 1, points: pts, resaltada: m.resaltada, pendiente: m.pendiente }); });
    });
    trazos.forEach(function (m) {
      var pts = m.points || [], g = m.resaltada ? 1.45 : 1;
      if (!pts.length) return;
      if (pts.length === 1) {
        svg.appendChild(svgEl('circle', { cx: pts[0][0] * nw, cy: pts[0][1] * nh, r: 6 * u * g, fill: ROJO_MARCA, stroke: '#fff', 'stroke-width': 2 * u }));
        return;
      }
      var d = 'M' + pts.map(function (p) { return (p[0] * nw).toFixed(1) + ' ' + (p[1] * nh).toFixed(1); }).join('L');
      var base = { d: d, fill: 'none', 'stroke-linecap': 'round', 'stroke-linejoin': 'round' };
      svg.appendChild(svgEl('path', Object.assign({ stroke: '#fff', 'stroke-width': 7 * u * g }, base)));
      svg.appendChild(svgEl('path', Object.assign({ stroke: ROJO_MARCA, 'stroke-width': 3.5 * u * g }, base)));
    });
    // Los números encima de todos los trazos, al inicio de cada uno.
    trazos.forEach(function (m) {
      var p = (m.points || [])[0];
      if (!p) return;
      var r = (m.resaltada ? 13 : 11) * u;
      var cx = Math.min(Math.max(p[0] * nw, r + u), nw - r - u), cy = Math.min(Math.max(p[1] * nh, r + u), nh - r - u);
      svg.appendChild(svgEl('circle', { cx: cx, cy: cy, r: r, fill: m.pendiente ? '#fff' : ROJO_MARCA,
        stroke: m.pendiente ? ROJO_MARCA : '#fff', 'stroke-width': 2 * u }));
      var t = svgEl('text', { x: cx, y: cy, 'text-anchor': 'middle', 'dominant-baseline': 'central', fill: m.pendiente ? ROJO_MARCA : '#fff',
        'font-size': 12 * u, 'font-weight': 700, 'font-family': 'system-ui,-apple-system,Segoe UI,Roboto,sans-serif' });
      t.textContent = String(m.n);
      svg.appendChild(t);
    });
  }

  /**
   * Las marcas sobre la imagen del escenario. La imagen va recortada
   * (object-fit: cover), igual que el SVG con «slice»: coinciden punto a punto.
   */
  function capaMarcas(img, items) {
    var svg = svgEl('svg', { 'class': 'marcas', preserveAspectRatio: 'xMidYMid slice', 'aria-hidden': 'true' });
    function dibujar() {
      var nw = img.naturalWidth, nh = img.naturalHeight;
      if (!nw || !nh || !svg.isConnected) return;
      svg.setAttribute('viewBox', '0 0 ' + nw + ' ' + nh);
      var r = svg.getBoundingClientRect();
      trazarMarcas(svg, items, nw, nh, Math.max(r.width / nw, r.height / nh) || 1);
    }
    if (img.complete) setTimeout(dibujar, 0); else img.addEventListener('load', dibujar);
    if (window.ResizeObserver) new ResizeObserver(dibujar).observe(svg);
    return svg;
  }

  /** ¿Hay lápiz? Solo si el planificador hace renders: las marcas son para el siguiente. */
  function puedeMarcar() { return ((estado.renders || {}).max || 0) > 0 && !!local.session; }

  /**
   * El lápiz sobre la imagen del escenario: su render, la foto de su espacio o
   * la del catálogo. Si ya marcó esa imagen, se ven sus marcas, que se pueden
   * ocultar. Con `soloVer` (va un render en camino) se ven, pero ya no se
   * tocan: son las que ese render está aplicando.
   */
  function marcable(img, rutaImg, soloVer) {
    if (!puedeMarcar()) return;
    var m = estado.marks && estado.marks.image === rutaImg ? estado.marks : null;
    if (m && !marcasOcultas) ui.render.appendChild(capaMarcas(img, m.items));
    if (soloVer) return;
    var b = boton('lapiz', null, function () { abrirMarcas(img.src, rutaImg, m ? m.items : [], b); });
    b.innerHTML = ICONOS.lapiz;
    b.title = T.markDraw;
    b.setAttribute('aria-label', T.markDraw);
    ui.render.appendChild(b);
    ui.render.classList.add('con-lapiz');
    if (!m) return;
    var ojo = botonLibre('ojo', null, function () { marcasOcultas = !marcasOcultas; pintar(); });
    ojo.innerHTML = marcasOcultas ? ICONOS.ojo : ICONOS.ojoNo;
    ojo.title = marcasOcultas ? T.markShow : T.markHide;
    ojo.setAttribute('aria-label', ojo.title);
    ojo.setAttribute('aria-pressed', marcasOcultas ? 'false' : 'true');
    ui.render.appendChild(ojo);
    ui.render.classList.add('con-ojo');
  }

  /** «Marqué 2 cosas en la imagen de Cocina Bambú: 1) … (en 2 lugares); 2) …», dentro del largo de un mensaje (Tino tiene el texto completo). */
  function textoMarcas(items, producto) {
    var plantilla = items.length === 1 ? T.markMsg1 : T.markMsgN, de = producto ? f(T.markOf, { p: producto.name }) : '';
    var espacio = Math.max(40, Math.floor((560 - f(plantilla, { n: items.length, p: de, l: '' }).length) / items.length) - 5 - 18);
    return f(plantilla, { n: items.length, p: de, l: items.map(function (m, i) {
      var c = m.comment.length > espacio ? m.comment.slice(0, espacio - 1).trim() + '…' : m.comment;
      var lugares = trazosDe(m).length;
      return (i + 1) + ') ' + c + (lugares > 1 ? ' ' + f(T.markPlaces, { n: lugares }) : '');
    }).join('; ') });
  }

  var EDITOR_CSS = [
    ':host{all:initial;font-family:inherit}',
    '*{box-sizing:border-box}[hidden]{display:none!important}',
    '.v{position:fixed;inset:0;z-index:2147483000;display:flex;flex-direction:column;background:rgba(17,14,11,.97);color:#fff;',
    'font-family:inherit;-webkit-font-smoothing:antialiased;animation:pl-in .18s ease-out;outline:none}',
    '@keyframes pl-in{from{opacity:0}to{opacity:1}}',
    '.bar{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:12px 16px}',
    '.bar span{min-width:0;font-size:15px;font-weight:700;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}',
    '.tools{display:flex;gap:6px;flex:none}',
    '.tools button{height:40px;min-width:40px;padding:0 12px;border-radius:999px;border:1px solid rgba(255,255,255,.25);background:rgba(255,255,255,.08);',
    'color:#fff;font:inherit;font-size:14px;line-height:1;cursor:pointer;display:flex;align-items:center;justify-content:center;gap:6px}',
    '.tools button svg{width:18px;height:18px;flex:none}',
    '.tools button:hover:not(:disabled){background:rgba(255,255,255,.18)}.tools button:disabled{opacity:.4;cursor:default}',
    '.tools button:focus-visible{outline:2px solid #fff;outline-offset:2px}',
    '.lienzo{flex:1;min-width:0;min-height:0;display:flex;align-items:center;justify-content:center;padding:0 16px}',
    '.marco{position:relative;flex:none;border-radius:6px;overflow:hidden;box-shadow:0 8px 30px rgba(0,0,0,.4)}',
    '.marco img{display:block;width:100%;height:100%;user-select:none;-webkit-user-drag:none;pointer-events:none}',
    '.trazos{position:absolute;inset:0;width:100%;height:100%;touch-action:none;cursor:crosshair}.trazos.sobre{cursor:pointer}',
    // El ícono para abrir la burbuja de una marca: con el mouse encima o con Tab.
    '.chip{position:absolute;width:30px;height:30px;margin-top:-15px;padding:0;border:0;border-radius:50%;background:#fff;color:#1f1b17;',
    'display:grid;place-items:center;cursor:pointer;box-shadow:0 2px 10px rgba(0,0,0,.35);opacity:0;pointer-events:none;transform:scale(.85);',
    'transition:opacity .12s,transform .12s}',
    '.chip svg{width:17px;height:17px}.chip.ver,.chip:focus-visible{opacity:1;pointer-events:auto;transform:none}',
    '.chip:focus-visible{outline:2px solid #fff;outline-offset:2px}',
    '.burbuja{position:absolute;z-index:2;background:#fff;color:#1f1b17;border-radius:14px;padding:12px;box-shadow:0 10px 32px rgba(0,0,0,.45);',
    'animation:pl-pop .14s ease-out}',
    '@keyframes pl-pop{from{opacity:0;transform:scale(.96)}to{opacity:1;transform:none}}',
    '.cola{position:absolute;width:14px;height:14px;background:#fff;transform:rotate(45deg);border-radius:2px}',
    '.cab{position:relative;display:flex;align-items:center;gap:8px;font-size:14px;font-weight:700;margin-bottom:8px}',
    '.cab .n{width:22px;height:22px;flex:none;border-radius:50%;background:' + ROJO_MARCA + ';color:#fff;font-size:12px;display:grid;place-items:center}',
    '.burbuja textarea{position:relative;display:block;width:100%;resize:none;border:1.5px solid #e3dcd3;border-radius:10px;padding:8px 10px;',
    'font:inherit;font-size:14px;color:inherit;background:#fff;line-height:1.4}',
    '.burbuja textarea:focus{outline:none;border-color:var(--c);box-shadow:0 0 0 3px var(--c-soft)}',
    '.burbuja .nota{position:relative;margin:6px 0 0;color:#6f665d;font-size:12.5px;line-height:1.4}',
    '.acc{position:relative;display:flex;align-items:center;justify-content:space-between;gap:8px;margin-top:10px}',
    '.quitar{border:0;background:none;color:#8a8077;font:inherit;font-size:13px;display:flex;align-items:center;gap:5px;cursor:pointer;padding:6px 2px;white-space:nowrap}',
    '.quitar svg{width:16px;height:16px}.quitar:hover{color:#c62828}.quitar.mas{margin-right:auto}.quitar.mas:hover{color:var(--c)}',
    '.listo{border:0;border-radius:999px;background:var(--c);color:var(--on);font:inherit;font-weight:700;font-size:13px;padding:8px 18px;cursor:pointer}',
    '.quitar:focus-visible,.listo:focus-visible{outline:2px solid var(--c);outline-offset:2px;border-radius:999px}',
    '.pie{flex:none;display:flex;flex-direction:column;align-items:center;gap:8px;padding:12px 16px 16px}',
    '.pie .err{margin:0;background:#fce4e2;color:#b3261e;border-radius:999px;padding:6px 14px;font-size:13px}.pie .err:empty{display:none}',
    '.barra{display:flex;align-items:center;gap:14px;max-width:100%;min-height:52px;background:rgba(255,255,255,.1);',
    'border:1px solid rgba(255,255,255,.14);border-radius:999px;padding:6px 18px}',
    '.barra .txt{font-size:14px;color:rgba(255,255,255,.85);line-height:1.35}',
    '.barra .ghost{border:0;background:none;color:rgba(255,255,255,.75);font:inherit;font-size:13px;text-decoration:underline;cursor:pointer;',
    'padding:6px 2px;white-space:nowrap}',
    '.barra button:focus-visible{outline:2px solid #fff;outline-offset:2px}',
    '@media (max-width:700px){.bar{padding:10px}.tools .lbl{display:none}.lienzo{padding:0 10px}.pie{padding:10px}',
    '.barra{width:100%;border-radius:18px;padding:8px 14px;gap:10px}.barra .txt{flex:1;font-size:13px}',
    // 16px: el teléfono no acerca la página al escribir.
    '.burbuja textarea{font-size:16px}}',
  ].join('');

  /**
   * El editor de marcas, sobre toda la página (como el visor): la imagen
   * entera, sin recortes, para dibujar encima con el dedo o el mouse. Cada
   * trazo abre una burbuja junto al número para escribir qué cambiaría; con el
   * mouse encima de un trazo aparece el ícono que la vuelve a abrir, y en el
   * teléfono basta tocarlo.
   *
   * Mientras no haya escrito, los trazos que siguen son de la misma marca (dos
   * lámparas: dos líneas, un comentario); con el comentario escrito, el
   * siguiente es otra, o se suma con «Agregar línea».
   *
   * No hay nada que enviar: al terminar cada comentario se guarda, y Tino ya lo
   * tiene en su contexto. Al cerrar, con chat, se le cuenta todo junto: arma la
   * propuesta y responde una sola vez.
   */
  function abrirMarcas(src, rutaImg, previas, origen) {
    var cap = document.createElement('div');
    cap.setAttribute('data-stackline-planner-marcas', '');
    cap.setAttribute('data-lenis-prevent', '');
    document.body.appendChild(cap);
    var sr = cap.attachShadow ? cap.attachShadow({ mode: 'open' }) : cap;
    var estilo = el('style'); estilo.textContent = EDITOR_CSS; sr.appendChild(estilo);
    var v = el('div', 'v');
    v.tabIndex = -1;
    v.setAttribute('role', 'dialog');
    v.setAttribute('aria-modal', 'true');
    v.setAttribute('aria-label', T.markTitle);
    v.style.setProperty('--c', ui.color);
    v.style.setProperty('--on', contraste(ui.color));
    v.style.setProperty('--c-soft', mezclar(ui.color, '#ffffff', 0.85));

    function herramienta(icono, texto, accion) {
      var b = el('button');
      b.type = 'button';
      b.title = texto;
      b.setAttribute('aria-label', texto);
      b.innerHTML = icono;
      if (icono.indexOf('<svg') === 0) b.appendChild(el('span', 'lbl', texto));
      b.addEventListener('click', accion);
      return b;
    }
    var bar = el('div', 'bar');
    bar.appendChild(el('span', null, T.markTitle));
    var tools = el('div', 'tools');
    var deshacer = herramienta(ICONOS.deshacer, T.markUndo, quitarUltima);
    var cerrarBtn = herramienta('✕', T.close, terminar);
    tools.appendChild(deshacer);
    tools.appendChild(cerrarBtn);
    bar.appendChild(tools);

    var lienzo = el('div', 'lienzo');
    var marco = el('div', 'marco');
    var img = el('img');
    img.alt = '';
    img.draggable = false;
    marco.appendChild(img);
    var svg = svgEl('svg', { 'class': 'trazos', preserveAspectRatio: 'none', role: 'img', 'aria-label': T.markHint });
    marco.appendChild(svg);
    lienzo.appendChild(marco);

    var pie = el('div', 'pie');
    var error = el('p', 'err');
    error.setAttribute('role', 'alert');
    var barra = el('div', 'barra');
    var resumen = el('span', 'txt');
    resumen.setAttribute('aria-live', 'polite');
    var borrar = el('button', 'ghost', T.markClear);
    borrar.type = 'button';
    borrar.addEventListener('click', function () { cerrarBurbuja(false); marcas = []; encima = sumarA = -1; error.textContent = ''; refrescar(); autoguardar(); });
    barra.appendChild(resumen);
    barra.appendChild(borrar);
    pie.appendChild(error);
    pie.appendChild(barra);
    v.appendChild(bar);
    v.appendChild(lienzo);
    v.appendChild(pie);
    sr.appendChild(v);
    var overflowPrevio = document.documentElement.style.overflow;
    document.documentElement.style.overflow = 'hidden';

    var marcas = (previas || []).map(function (m) { return { trazos: trazosDe(m), comment: m.comment || '' }; });
    // El orden en que se dibujó cada trazo (su marca), para deshacer el último.
    var historial = [];
    marcas.forEach(function (m) { m.trazos.forEach(function () { historial.push(m); }); });
    // actual: el trazo en curso; toque: el dedo o el clic que lo empezó.
    var actual = null, toque = null, nw = 0, nh = 0, k = 1;
    // abierta: la marca cuya burbuja está abierta (y el trazo donde se abrió); encima: el trazo (de planos()) con el mouse encima.
    var abierta = -1, ancla = 0, burbuja = null, encima = -1, chips = [], ocultarChip = 0;
    // sumarA: la marca a la que va el siguiente trazo («Agregar línea»).
    var sumarA = -1;
    // guardadas: lo que ya tiene el servidor; sabidas: lo que Tino ya sabía al abrir.
    var guardadas = JSON.stringify(conTexto()), sabidas = conTexto().map(function (m) { return JSON.stringify(m); });
    var guardando = null, porGuardar = 0, fallo = '', huboCambios = false, cerrando = false, salirIgual = false;
    var R = 11;

    /** Todos los trazos, uno por uno: {i: su marca, j: cuál de la marca, points}. */
    function planos() {
      var l = [];
      marcas.forEach(function (m, i) { m.trazos.forEach(function (p, j) { l.push({ i: i, j: j, points: p }); }); });
      return l;
    }
    /** La marca que aún no dice qué cambiar (la última; -1 si todas dicen): a ella se suman los trazos que siguen. */
    function sinTexto() {
      for (var i = marcas.length - 1; i >= 0; i--) if (!marcas[i].comment.trim()) return i;
      return -1;
    }
    /** Las que ya dicen qué cambiar, como las recibe el servidor. */
    function conTexto() {
      return marcas.filter(function (m) { return m.comment.trim(); }).map(function (m) {
        return { points: m.trazos[0], more: m.trazos.slice(1), comment: m.comment.replace(/\s+/g, ' ').trim() };
      });
    }

    /** La imagen entera dentro del espacio libre; el SVG la cubre exacta. */
    function medir() {
      nw = img.naturalWidth; nh = img.naturalHeight;
      if (!nw || !nh) return;
      var cs = getComputedStyle(lienzo);
      var W = Math.max(lienzo.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight), 50), H = Math.max(lienzo.clientHeight, 50);
      k = Math.min(W / nw, H / nh);
      marco.style.width = Math.round(nw * k) + 'px';
      marco.style.height = Math.round(nh * k) + 'px';
      svg.setAttribute('viewBox', '0 0 ' + nw + ' ' + nh);
      pintarTrazos();
      ubicar();
    }
    function pintarTrazos() {
      if (!nw) return;
      var bajo = encima >= 0 ? (planos()[encima] || {}).i : -1;
      var todas = marcas.map(function (m, i) {
        return { n: i + 1, points: m.trazos[0], more: m.trazos.slice(1), resaltada: i === abierta || i === bajo || i === sumarA, pendiente: i !== abierta && !m.comment.trim() };
      });
      if (actual && toque && toque.movido) todas.push({ n: (toque.marca >= 0 ? toque.marca : marcas.length) + 1, points: actual, resaltada: true });
      trazarMarcas(svg, todas, nw, nh, k);
    }
    function refrescar() {
      pintarTrazos();
      pintarChips();
      pintarPie();
      ubicar();
    }
    /** Abajo: qué sigue (dibujar, escribir lo que falta) o que Tino ya lo tiene. */
    function pintarPie() {
      var n = marcas.length, falta = sinTexto(), texto;
      if (sumarA >= 0) texto = f(T.markAddHint, { n: sumarA + 1 });
      else if (!n) texto = T.markHint;
      else if (falta >= 0 && falta !== abierta) texto = f(T.markMissing, { n: falta + 1 });
      else {
        texto = f(n === 1 ? T.markCount1 : T.markCountN, { n: n });
        if (guardando) texto += ' · ' + T.markSaving;
        else if (conTexto().length && JSON.stringify(conTexto()) === guardadas) texto += ' · ' + (config.chat ? f(T.markKnown, { t: T.tinoName }) : T.markSaved);
      }
      if (resumen.textContent !== texto) resumen.textContent = texto;
      borrar.hidden = !n;
      deshacer.disabled = !n;
    }

    /** El centro del número de un trazo, en px de la pantalla. */
    function numeroEn(pts) {
      var r = marco.getBoundingClientRect(), p = pts[0];
      return {
        x: r.left + Math.min(Math.max(p[0] * r.width, R + 1), r.width - R - 1),
        y: r.top + Math.min(Math.max(p[1] * r.height, R + 1), r.height - R - 1),
      };
    }
    /** El trazo (de planos()) bajo el punto (de 0 a 1), por la línea o su número; -1 si no hay ninguno cerca. */
    function trazoEn(p) {
      var W = nw * k, H = nh * k, x = p[0] * W, y = p[1] * H, mejor = -1, min = 12;
      function aSegmento(a, b) {
        var ax = a[0] * W, ay = a[1] * H, dx = b[0] * W - ax, dy = b[1] * H - ay, l = dx * dx + dy * dy;
        var t = l ? Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / l)) : 0;
        return Math.sqrt(Math.pow(x - ax - t * dx, 2) + Math.pow(y - ay - t * dy, 2));
      }
      planos().forEach(function (m, i) {
        var pts = m.points, d = Infinity;
        var cx = Math.min(Math.max(pts[0][0] * W, R + 1), W - R - 1), cy = Math.min(Math.max(pts[0][1] * H, R + 1), H - R - 1);
        d = Math.max(0, Math.sqrt(Math.pow(x - cx, 2) + Math.pow(y - cy, 2)) - R);
        for (var j = 1; j < pts.length; j++) d = Math.min(d, aSegmento(pts[j - 1], pts[j]));
        if (d <= min) { min = d; mejor = i; }
      });
      return mejor;
    }

    function pintarChips() {
      chips.forEach(function (c) { c.remove(); });
      chips = planos().map(function (m) {
        var c = el('button', 'chip');
        c.type = 'button';
        c.innerHTML = ICONOS.chat;
        c.title = f(T.markOpen, { n: m.i + 1 });
        c.setAttribute('aria-label', c.title);
        c.addEventListener('click', function () { abrirBurbuja(m.i, true, m.j); });
        c.addEventListener('pointerenter', function () { clearTimeout(ocultarChip); });
        c.addEventListener('pointerleave', programarOcultar);
        v.insertBefore(c, burbuja ? burbuja.el : null);
        return c;
      });
    }
    function mostrarChip(i) {
      var de = i >= 0 ? planos()[i] : null;
      chips.forEach(function (c, j) { c.classList.toggle('ver', j === i && !!de && de.i !== abierta); });
    }
    /** Con el mouse encima de un trazo: se resalta y aparece su ícono. */
    function sobrevolar(i) {
      svg.classList.toggle('sobre', i >= 0);
      if (i < 0) { if (encima >= 0) programarOcultar(); return; }
      clearTimeout(ocultarChip);
      if (i === encima) return;
      encima = i;
      pintarTrazos();
      mostrarChip(i);
    }
    function programarOcultar() {
      clearTimeout(ocultarChip);
      ocultarChip = setTimeout(function () {
        encima = -1;
        svg.classList.remove('sobre');
        mostrarChip(-1);
        pintarTrazos();
      }, 220);
    }

    /** Los íconos junto a cada número y la burbuja abierta, sobre la imagen como esté ahora. */
    function ubicar() {
      if (!nw) return;
      var VW = v.clientWidth;
      var r = marco.getBoundingClientRect(), todos = planos();
      chips.forEach(function (c, i) {
        if (!todos[i]) return;
        // Del lado contrario a donde va el trazo, para no taparlo.
        var pts = todos[i].points, p = numeroEn(pts), medio = 0;
        pts.forEach(function (q) { medio += q[0]; });
        medio = r.left + medio / pts.length * r.width;
        var der = p.x + R + 6, izq = p.x - R - 6 - 30;
        var x = medio > p.x + 2 ? (izq >= 4 ? izq : der) : (der + 30 <= VW - 4 ? der : izq);
        c.style.left = x + 'px';
        c.style.top = p.y + 'px';
      });
      ubicarBurbuja();
    }
    /**
     * Junto al número, del lado que menos tape el trazo (en el teléfono, debajo
     * o encima, a lo ancho), con la cola hacia el número. Nunca bajo la barra
     * de arriba, la de abajo ni el teclado.
     */
    function ubicarBurbuja() {
      if (!burbuja) return;
      var suyos = marcas[abierta].trazos, b = burbuja.el, c = numeroEn(suyos[ancla] || suyos[0]), VW = v.clientWidth, vv = window.visualViewport;
      var arriba = bar.getBoundingClientRect().bottom + 6;
      var abajo = pie.getBoundingClientRect().top - 6;
      if (vv) abajo = Math.min(abajo, vv.offsetTop + vv.height - 8);
      var angosto = VW <= 600, w = angosto ? VW - 20 : Math.min(330, VW - 20), sep = R + 12;
      b.style.width = w + 'px';
      var h = b.offsetHeight;
      // Lo que ocupa en pantalla cada trazo de la marca; tz, el de la burbuja.
      var r = marco.getBoundingClientRect();
      var cajas = suyos.map(function (pts) {
        var o = { l: Infinity, t: Infinity, r: -Infinity, b: -Infinity };
        pts.forEach(function (p) {
          var x = r.left + p[0] * r.width, y = r.top + p[1] * r.height;
          o.l = Math.min(o.l, x); o.r = Math.max(o.r, x); o.t = Math.min(o.t, y); o.b = Math.max(o.b, y);
        });
        return o;
      });
      var tz = cajas[ancla] || cajas[0];
      function caja(lado) {
        var x, y;
        if (lado === 'der' || lado === 'izq') {
          x = lado === 'der' ? c.x + sep : c.x - sep - w;
          y = Math.max(arriba, Math.min(c.y - 26, abajo - h));
        } else {
          x = Math.min(Math.max(c.x - w / 2, 10), VW - w - 10);
          y = lado === 'abajo' ? c.y + sep : c.y - sep - h;
        }
        return {
          x: x, y: y,
          cabe: x >= 10 && x + w <= VW - 10 && y >= arriba && y + h <= abajo,
          // Una línea recta no tiene área: se le da el grosor con que se ve.
          tapa: cajas.reduce(function (s, z) {
            return s + Math.max(0, Math.min(x + w, z.r + 4) - Math.max(x, z.l - 4)) * Math.max(0, Math.min(y + h, z.b + 4) - Math.max(y, z.t - 4));
          }, 0),
        };
      }
      // Primero el lado contrario a donde va el trazo; a igual tapado, gana el primero.
      var lados = angosto ? ['abajo', 'arriba'] : (tz.l + tz.r) / 2 > c.x ? ['izq', 'der', 'abajo', 'arriba'] : ['der', 'izq', 'abajo', 'arriba'];
      var mejor = null;
      lados.forEach(function (l) { var o = caja(l); if (o.cabe && (!mejor || o.tapa < mejor.tapa)) mejor = o; });
      if (!mejor) {
        // No cabe entera (el teclado abierto): lo más cerca del número que se vea.
        mejor = caja(lados[0]);
        mejor.x = Math.min(Math.max(mejor.x, 10), VW - w - 10);
        mejor.y = Math.max(arriba, Math.min(mejor.y, abajo - h));
      }
      var x = mejor.x, y = mejor.y;
      b.style.left = Math.round(x) + 'px';
      b.style.top = Math.round(y) + 'px';
      // La cola, del borde que mira al número.
      var cs = burbuja.cola.style;
      cs.left = cs.right = cs.top = cs.bottom = '';
      cs.display = '';
      if (c.x < x || c.x > x + w) {
        cs.top = Math.round(Math.min(Math.max(c.y - y - 7, 12), h - 26)) + 'px';
        cs[c.x < x ? 'left' : 'right'] = '-6px';
      } else if (c.y < y || c.y > y + h) {
        cs.left = Math.round(Math.min(Math.max(c.x - x - 7, 14), w - 28)) + 'px';
        cs[c.y < y ? 'top' : 'bottom'] = '-6px';
      } else cs.display = 'none';
    }

    /** La burbuja de la marca i, junto a su trazo j (sin j, el último que dibujó). */
    function abrirBurbuja(i, enfocar, j) {
      cerrarBurbuja(false);
      abierta = i;
      sumarA = -1;
      var m = marcas[i], varios = m.trazos.length > 1, pregunta = varios ? f(T.markLines, { n: m.trazos.length }) : T.markPlaceholder;
      ancla = j != null ? j : m.trazos.length - 1;
      var b = el('div', 'burbuja');
      b.setAttribute('role', 'group');
      b.setAttribute('aria-label', pregunta + ' (' + (i + 1) + ')');
      var cola = el('span', 'cola');
      b.appendChild(cola);
      var cab = el('div', 'cab');
      cab.appendChild(el('span', 'n', String(i + 1)));
      cab.appendChild(el('span', null, pregunta));
      b.appendChild(cab);
      var t = el('textarea');
      t.rows = 2;
      t.maxLength = LARGO_MARCA;
      t.placeholder = T.markWrite;
      t.value = m.comment;
      t.setAttribute('aria-label', pregunta + ' (' + (i + 1) + ')');
      // Antes de escribir, los trazos que siguen se suman a esta marca.
      var nota = el('p', 'nota', T.markGroup);
      nota.hidden = !!m.comment.trim();
      t.addEventListener('input', function () { m.comment = t.value; nota.hidden = !!t.value.trim(); ubicarBurbuja(); });
      // Enter cierra la burbuja y guarda (Mayús+Enter, salto de línea).
      t.addEventListener('keydown', function (e) { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); cerrarBurbuja(true); } });
      b.appendChild(t);
      b.appendChild(nota);
      var acc = el('div', 'acc');
      var quitar = el('button', 'quitar');
      quitar.type = 'button';
      quitar.innerHTML = ICONOS.basura;
      quitar.appendChild(el('span', null, T.markDelete));
      quitar.setAttribute('aria-label', f(T.markRemove, { n: i + 1 }));
      quitar.addEventListener('click', function () { quitarMarca(i); });
      var listo = el('button', 'listo', T.markDone);
      listo.type = 'button';
      listo.addEventListener('click', function () { cerrarBurbuja(true); });
      acc.appendChild(quitar);
      if (m.comment.trim() && m.trazos.length < MAX_TRAZOS) {
        var otra = el('button', 'quitar mas');
        otra.type = 'button';
        otra.innerHTML = ICONOS.lapiz;
        otra.appendChild(el('span', null, T.markAddLine));
        otra.addEventListener('click', function () { cerrarBurbuja(true); sumarA = i; refrescar(); });
        acc.appendChild(otra);
      }
      acc.appendChild(listo);
      b.appendChild(acc);
      v.appendChild(b);
      burbuja = { el: b, cola: cola, t: t };
      pintarTrazos();
      pintarPie();
      mostrarChip(-1);
      ubicarBurbuja();
      if (enfocar) {
        // En el mismo toque, para que el teléfono abra el teclado.
        try { t.focus({ preventScroll: true }); } catch (e) { t.focus(); }
        setTimeout(function () { if (burbuja && burbuja.t === t && sr.activeElement !== t) try { t.focus({ preventScroll: true }); } catch (e) { /* nada */ } }, 0);
      }
    }
    /** Cierra la burbuja; lo que escribió queda guardado. */
    function cerrarBurbuja(devolverFoco) {
      if (!burbuja) return;
      burbuja.el.remove();
      burbuja = null;
      abierta = -1;
      pintarTrazos();
      pintarPie();
      autoguardar();
      if (devolverFoco) try { v.focus({ preventScroll: true }); } catch (e) { /* nada */ }
    }
    function quitarMarca(i) {
      cerrarBurbuja(false);
      marcas.splice(i, 1);
      encima = sumarA = -1;
      error.textContent = '';
      refrescar();
      autoguardar();
      try { v.focus({ preventScroll: true }); } catch (e) { /* nada */ }
    }
    /** Deshacer: el último trazo que dibujó; si era el único de su marca, la marca. */
    function quitarUltima() {
      while (historial.length) {
        var m = historial.pop(), i = marcas.indexOf(m);
        if (i < 0) continue;
        if (m.trazos.length === 1) { quitarMarca(i); return; }
        cerrarBurbuja(false);
        m.trazos.pop();
        encima = sumarA = -1;
        error.textContent = '';
        refrescar();
        autoguardar();
        if (!m.comment.trim()) abrirBurbuja(i, true);
        return;
      }
    }
    /** Un trazo terminado: de la marca i o, con -1, de una nueva. */
    function agregarTrazo(pts, i) {
      if (i < 0) i = marcas.push({ trazos: [], comment: '' }) - 1;
      marcas[i].trazos.push(pts);
      historial.push(marcas[i]);
      encima = sumarA = -1;
      refrescar();
      // Ya dice qué cambiar: no hay nada más que escribir.
      if (marcas[i].comment.trim()) autoguardar(); else abrirBurbuja(i, true);
    }

    /** El punto bajo el dedo, de 0 a 1 sobre la imagen. */
    function punto(e) {
      var r = marco.getBoundingClientRect();
      var x = Math.min(1, Math.max(0, (e.clientX - r.left) / r.width)), y = Math.min(1, Math.max(0, (e.clientY - r.top) / r.height));
      return [Math.round(x * 10000) / 10000, Math.round(y * 10000) / 10000];
    }
    // Arrastrar dibuja un trazo (de una marca nueva o de la que aún no tiene
    // comentario); un toque sobre una marca abre su burbuja, con una burbuja
    // abierta la cierra y en un lugar libre deja un trazo de un punto.
    svg.addEventListener('pointerdown', function (e) {
      if (e.button > 0 || toque) return;
      e.preventDefault();
      var p = punto(e);
      var bajo = trazoEn(p), va = sumarA >= 0 ? sumarA : sinTexto();
      toque = { x: e.clientX, y: e.clientY, sobre: bajo >= 0 ? planos()[bajo] : null, cerro: !!burbuja, movido: false, marca: va };
      cerrarBurbuja(false);
      mostrarChip(-1);
      error.textContent = '';
      if (va >= 0 ? marcas[va].trazos.length < MAX_TRAZOS : marcas.length < MAX_MARCAS) actual = [p];
      else if (!toque.sobre && !toque.cerro) avisarTope(va);
      try { svg.setPointerCapture(e.pointerId); } catch (err) { /* nada */ }
    });
    svg.addEventListener('pointermove', function (e) {
      if (!toque) { if (e.pointerType === 'mouse' && nw) sobrevolar(trazoEn(punto(e))); return; }
      if (!toque.movido) {
        if (Math.abs(e.clientX - toque.x) + Math.abs(e.clientY - toque.y) < 6) return;
        toque.movido = true;
        encima = -1;
        if (!actual) avisarTope(toque.marca);
      }
      if (!actual) return;
      var eventos = e.getCoalescedEvents ? e.getCoalescedEvents() : [];
      (eventos.length ? eventos : [e]).forEach(function (ev) {
        var p = punto(ev), u = actual[actual.length - 1];
        if (actual.length < MAX_PUNTOS && Math.abs(p[0] - u[0]) + Math.abs(p[1] - u[1]) > 0.004) actual.push(p);
      });
      pintarTrazos();
    });
    /** Ya no caben más: líneas en la marca i (sin escribir) o, con -1, marcas. */
    function avisarTope(i) {
      error.textContent = i >= 0 ? f(T.markMaxLines, { n: i + 1 }) : f(T.markMax, { n: MAX_MARCAS });
    }
    function soltar(e) {
      if (!toque) return;
      var t = toque, trazo = actual;
      toque = null;
      actual = null;
      if (t.movido && trazo) { agregarTrazo(trazo, t.marca); return; }
      pintarTrazos();
      if (e.type === 'pointercancel') return;
      if (t.movido) { if (t.marca >= 0 && !marcas[t.marca].comment.trim()) abrirBurbuja(t.marca, true); return; }
      if (t.sobre) abrirBurbuja(t.sobre.i, true, t.sobre.j);
      else if (!t.cerro && trazo) agregarTrazo(trazo, t.marca);
    }
    svg.addEventListener('pointerup', soltar);
    svg.addEventListener('pointercancel', soltar);
    svg.addEventListener('pointerleave', function () { if (!toque && encima >= 0) programarOcultar(); });

    /** Guarda en cuanto termina lo que está pasando (cerrar una burbuja para abrir otra es un solo cambio). */
    function autoguardar() {
      salirIgual = false;
      clearTimeout(porGuardar);
      porGuardar = setTimeout(guardarMarcas, 0);
    }
    /** Las que ya dicen qué cambiar, al servidor: desde ahí Tino las tiene en su contexto. Una petición a la vez. */
    function guardarMarcas() {
      clearTimeout(porGuardar);
      if (guardando) return guardando.then(guardarMarcas);
      var items = conTexto(), clave = JSON.stringify(items);
      if (clave === guardadas) return Promise.resolve({ ok: true });
      guardando = pedir('POST', ruta('/marks'), { image: rutaImg, marks: items }).then(function (res) {
        guardando = null;
        if (res.ok) {
          guardadas = clave;
          huboCambios = true;
          estado = res.data;
          aviso = null;
          marcasOcultas = false;
          guardar();
          // Solo se quita el aviso de que no se pudo guardar.
          if (fallo && error.textContent.indexOf(fallo) === 0) error.textContent = '';
          fallo = '';
        } else {
          fallo = motivo(res);
          error.textContent = fallo;
        }
        pintarPie();
        return res;
      });
      pintarPie();
      return guardando;
    }
    /** La ✕: nada se pierde. Si algo faltaba por guardar, se guarda antes; si no se pudo, lo dice y otra ✕ sale igual. */
    function terminar() {
      if (cerrando) return;
      cerrarBurbuja(false);
      if (salirIgual) { salir(); return; }
      cerrando = true;
      guardarMarcas().then(function (res) {
        cerrando = false;
        if (res.ok) { salir(); return; }
        clearTimeout(porGuardar);
        salirIgual = true;
        error.textContent = motivo(res) + ' ' + T.markLeave;
      });
    }
    function salir() {
      cerrar();
      if (huboCambios) pintar();
      // Con chat, lo nuevo se le cuenta a Tino, todo junto: arma la propuesta con esos cambios.
      var items = JSON.parse(guardadas), enSuEspacio = estado.photo && estado.photo.url === rutaImg;
      if (config.chat && items.some(function (m) { return sabidas.indexOf(JSON.stringify(m)) < 0; })) contarMarcas(textoMarcas(items, enSuEspacio ? null : productoElegido()));
    }

    function tecla(e) {
      var escribiendoAqui = sr.activeElement && sr.activeElement.tagName === 'TEXTAREA';
      if (e.key === 'Escape') { e.preventDefault(); if (burbuja) cerrarBurbuja(true); else if (sumarA >= 0) { sumarA = -1; refrescar(); } else terminar(); }
      else if ((e.ctrlKey || e.metaKey) && (e.key === 'z' || e.key === 'Z') && !escribiendoAqui) { e.preventDefault(); quitarUltima(); }
    }
    var vv = window.visualViewport;
    document.addEventListener('keydown', tecla, true);
    window.addEventListener('resize', medir);
    // El teclado del teléfono achica lo visible: la burbuja se corre encima.
    if (vv) { vv.addEventListener('resize', ubicar); vv.addEventListener('scroll', ubicar); }
    img.addEventListener('load', medir);
    img.src = src;
    if (img.complete) medir();
    refrescar();
    cerrarBtn.focus();

    function cerrar() {
      clearTimeout(ocultarChip);
      clearTimeout(porGuardar);
      document.removeEventListener('keydown', tecla, true);
      window.removeEventListener('resize', medir);
      if (vv) { vv.removeEventListener('resize', ubicar); vv.removeEventListener('scroll', ubicar); }
      document.documentElement.style.overflow = overflowPrevio;
      if (cap.parentNode) cap.parentNode.removeChild(cap);
      if (origen && origen.isConnected) try { origen.focus(); } catch (err) { /* nada */ }
    }
  }

  /** Le cuenta a Tino lo que marcó; si está respondiendo, en cuanto termine. */
  function contarMarcas(texto) {
    if (ocupado) marcasPorContar = texto; else enviar(texto);
  }

  /** Mientras haya un render en camino, se consulta el estado (hasta 3 minutos). */
  function seguirRenders() {
    var enCamino = estado && estado.options.some(function (o) { return o.render && o.render.status === 'pending'; });
    if (!enCamino) { consultaHasta = 0; return; }
    if (!consultaHasta) consultaHasta = Date.now() + ESPERA_MAX_MS;
    if (consulta || Date.now() > consultaHasta) return;
    consulta = setTimeout(function () {
      consulta = null;
      if (ocupado) { seguirRenders(); return; }
      pedir('GET', ruta()).then(function (res) {
        if (res.ok && !ocupado) { estado = res.data; pintar(); } else seguirRenders();
      });
    }, CADA_MS);
  }

  /**
   * Un enlace normal (no window.open tras una llamada: los navegadores lo
   * bloquean). El servidor lo arma con la opción en pantalla y su último
   * render, así que se renueva con cada cambio.
   */
  function pintarContacto() {
    ui.btns.textContent = '';
    if (!estado.contact || !estado.contact.whatsappUrl) return;
    var a = el('a', 'primary', T.contact);
    a.href = estado.contact.whatsappUrl;
    a.target = '_blank';
    a.rel = 'noopener noreferrer';
    a.title = T.contactHint;
    a.addEventListener('click', avisarContacto);
    ui.btns.appendChild(a);
  }

  /** Deja constancia del contacto sin frenar la salida a WhatsApp (sendBeacon sobrevive al cambio de página). */
  function avisarContacto() {
    var o = activa();
    var cuerpo = JSON.stringify({ option: o ? o.letter : null });
    var u = BASE + '/' + KEY + ruta('/contact');
    try {
      if (navigator.sendBeacon && navigator.sendBeacon(u, new Blob([cuerpo], { type: 'text/plain;charset=UTF-8' }))) return;
    } catch (e) { /* sin beacon: se intenta con fetch */ }
    try {
      fetch(u, { method: 'POST', headers: { 'Content-Type': 'text/plain;charset=UTF-8' }, body: cuerpo, keepalive: true }).catch(function () {});
    } catch (e) { /* no detiene el contacto */ }
  }

  function pintarPresupuesto() {
    if (root.activeElement === ui.budget) return;
    var monto = presupuestoPendiente != null ? presupuestoPendiente : estado.budget;
    ui.budget.value = monto != null ? Number(monto).toLocaleString('en-US', { maximumFractionDigits: 2 }) : '';
  }

  function pintarTipos() {
    ui.types.textContent = '';
    // Oculto, no se pinta ni se piden sus productos.
    if (!conCatalogo()) return;
    var busca = ui.buscaLado.input.value;
    if (terminosBusca(busca).length) {
      ui.types.appendChild(resultados(busca, function (p) { elegirProducto(p, categoriaDe(p)); }));
      return;
    }
    var fijos = el('div', 'chips');
    (config.projectTypes || []).forEach(function (t) {
      var b = boton('chip' + (estado.projectType === t.code ? ' on' : ''), t.label, function () { elegirTipo(t.code); });
      b.setAttribute('aria-pressed', estado.projectType === t.code ? 'true' : 'false');
      b.disabled = ocupado;
      fijos.appendChild(b);
    });
    if (fijos.childNodes.length) ui.types.appendChild(fijos);
    var cats = config.categories || [];
    var actual = categoriaActual();
    if (!actual) return;
    // Con una sola categoría el chip sobra: va directo la lista.
    if (cats.length > 1 || fijos.childNodes.length) {
      var fila = el('div', 'chips');
      cats.forEach(function (c) {
        var b = botonLibre('chip' + (c.id === actual.id ? ' on' : ''), c.name, function () {
          local.cat = c.id;
          guardar();
          pintar();
        });
        b.setAttribute('aria-pressed', c.id === actual.id ? 'true' : 'false');
        fila.appendChild(b);
      });
      ui.types.appendChild(fila);
    }
    var lista = el('div', 'prods');
    var ps = productos[actual.id];
    if (!ps && fallos[actual.id]) {
      // Sin reintento automático: cada repintado volvería a pedirla.
      lista.appendChild(el('p', 'hint', fallos[actual.id]));
      lista.appendChild(boton('rbtn', T.retry, function () { fallos[actual.id] = null; cargarProductos(actual.id); pintar(); }));
    } else if (!ps) {
      cargarProductos(actual.id);
      lista.appendChild(el('p', 'hint', T.loadingProducts));
    } else if (!ps.length) {
      lista.appendChild(el('p', 'hint', T.noProducts));
    }
    (ps || []).forEach(function (p) {
      lista.appendChild(tarjeta(p, function () { elegirProducto(p, actual.id); }));
    });
    ui.types.appendChild(lista);
  }

  /** Un producto de la lista: foto, nombre y precio de referencia. */
  function tarjeta(p, accion) {
    var on = estado.projectType === p.type;
    var b = boton('prod' + (on ? ' on' : ''), null, accion);
    b.setAttribute('aria-pressed', on ? 'true' : 'false');
    b.disabled = ocupado;
    if (p.summary) b.title = p.summary;
    var foto = el(p.image ? 'img' : 'span', p.image ? null : 'ph');
    if (p.image) { foto.src = url(p.image); foto.alt = ''; foto.loading = 'lazy'; foto.decoding = 'async'; }
    b.appendChild(foto);
    var tx = el('span', 'pt');
    tx.appendChild(el('b', null, p.name));
    tx.appendChild(el('small', null, precioLista(p)));
    b.appendChild(tx);
    return b;
  }

  /** La categoría que se está viendo: la que eligió (si sigue en el planificador) o la primera. */
  function categoriaActual() {
    var cats = config.categories || [];
    for (var i = 0; i < cats.length; i++) if (cats[i].id === local.cat) return cats[i];
    return cats[0] || null;
  }

  function cargarProductos(id) {
    if (cargando[id]) return;
    cargando[id] = true;
    pedir('GET', '/categories/' + id + '/products').then(function (res) {
      cargando[id] = false;
      if (res.ok && Array.isArray(res.data)) productos[id] = res.data;
      else fallos[id] = motivo(res);
      pintar();
      pintarVitrina();
    });
  }

  /** «Q 950 / m²», o «Precio por confirmar» si la empresa aún no lo tiene. */
  function precioLista(p) {
    if (p.price == null) return T.priceTbd;
    return p.unit ? f(T.perUnit, { p: dinero(p.price), u: p.unit }) : dinero(p.price);
  }

  function elegirProducto(p, cat) {
    local.cat = cat;
    // Para pintar las medidas tras recargar la página sin volver a pedir la lista.
    local.prod = { type: p.type, name: p.name, unit: p.unit, image: p.image };
    guardar();
    if (estado.projectType === p.type) { if (!volverAlOriginal(p)) pintar(); return; }
    elegirTipo(p.type);
  }

  /**
   * Tocó otra vez el producto que ya tenía: vuelve a verlo como en el catálogo,
   * sin los cambios ni las marcas que llevaba (sus propuestas no se borran:
   * Tino puede regresarlas). false si no tiene foto o no llevaba nada.
   */
  function volverAlOriginal(p) {
    var lleva = estado.options.some(function (o) { return o.projectType === p.type; });
    if (!p.image || !(lleva || estado.marks)) return false;
    var letra = estado.activeOption, marcas = !!estado.marks;
    local.viendo = null;
    guardar();
    ocupar(true);
    pedir('POST', ruta('/update'), { projectType: p.type, original: true }).then(function (res) {
      aplicar(res, function (d) {
        estado = d;
        // Ya estaba en la original: no hay nada que contarle.
        if (d.activeOption === letra && marcas === !!d.marks) return;
        local.replies = [];
        local.messages.push({ from: 'bot', text: f(T.backOriginal, { p: p.name }) +
          (config.chat ? ' ' + (puedeMarcar() ? T.backDraw : T.backTell) : '') });
        guardar();
      });
    });
    return true;
  }

  /** El producto de la lista que tiene elegido (código p{id}), o null si es un tipo fijo o nada. */
  function productoElegido() {
    var t = estado && estado.projectType;
    if (!t || !/^p\d+$/.test(t)) return null;
    return productoPorTipo(t) || (local.prod && local.prod.type === t ? local.prod : null)
      || (local.vistos || []).filter(function (v) { return v.type === t; })[0] || null;
  }

  function porArea(u) { return /^(m²|m2|mt2|mts2|metros? cuadrados?)$/i.test(String(u || '').trim()); }

  // ── el catálogo en el chat ─────────────────────────────────────────────
  /** El cajón del catálogo: al planificar con catálogo siempre; con chat o desde una imagen, si la empresa lo deja ver ahí. */
  function catalogoEnChat() {
    return !!(ui.cajon && local.mode && (local.mode === 'catalog' || config.chatCatalog) && (config.categories || []).length);
  }

  /** Lo abrió a mano (o lo cerró): al planificar con catálogo empieza desplegado. */
  function abiertoAMano() {
    return local.catAbierto != null ? local.catAbierto : local.mode === 'catalog';
  }

  /** Palabras sin contenido para buscar (como PlannerBusqueda en el servidor: si cambia una, cambia la otra). */
  var VACIAS = {};
  ('de la el en un al lo se mi tu su es no si le ya me of in on to an or is it my at by ' +
    'los las una uno unos unas del con sin para por que como mas muy hay son sus tus mis este esta estos estas ese esa algo algun alguna ' +
    'otro otra otros otras tipo tipos tienen tiene tengo quiero queria busco necesito puedo pueden ver venden ' +
    'the and for with you your have what any some want need show other others type types kind kinds')
    .split(' ').forEach(function (w) { VACIAS[w] = true; });

  /** «Pérgola» → «pergola». */
  function normalizar(t) {
    t = String(t || '').toLowerCase();
    return (t.normalize ? t.normalize('NFD') : t).replace(/[\u0300-\u036f]/g, '');
  }
  function palabras(t) { return normalizar(t).split(/[^a-z0-9]+/).filter(Boolean); }
  /** Las palabras que sirven para buscar: de 3 letras o más y con contenido. */
  function terminos(t) {
    var vistos = {};
    return palabras(t).filter(function (w) { if (w.length < 3 || VACIAS[w] || vistos[w]) return false; vistos[w] = true; return true; });
  }
  /** Por el comienzo de la palabra («pérg» → «Pérgola»), y el plural con el singular. */
  function coincide(t, w) {
    if (w.indexOf(t) === 0) return true;
    var sobra = t.slice(w.length);
    return w.length >= 4 && t.indexOf(w) === 0 && (sobra === 's' || sobra === 'es');
  }

  /**
   * Los productos que más palabras de la búsqueda cumplen; entre ellos, primero
   * los que las tienen en el nombre o la categoría. Igual que el servidor.
   */
  function buscar(ts, lista) {
    if (!ts.length) return [];
    var puntos = [];
    lista.forEach(function (p, i) {
      var titulo = palabras(p.name + ' ' + (p.category || '')), resto = palabras(p.summary || '');
      var cumple = 0, peso = 0, fuerte = false, usados = [];
      ts.forEach(function (t) {
        if (titulo.some(function (w) { return coincide(t, w); })) { cumple++; peso += 2; usados.push(t); if (t.length >= 4) fuerte = true; }
        else if (resto.some(function (w) { return coincide(t, w); })) { cumple++; peso += 1; usados.push(t); }
      });
      if (cumple) puntos.push({ p: p, cumple: cumple, peso: peso, i: i, fuerte: fuerte, usados: usados });
    });
    var mejor = 0;
    puntos.forEach(function (x) { if (x.cumple > mejor) mejor = x.cumple; });
    return puntos.filter(function (x) { return x.cumple === mejor; })
      .sort(function (a, b) { return b.peso - a.peso || a.i - b.i; });
  }

  /**
   * El buscador de arriba del catálogo: lupa, campo y (si hay texto) Esc lo vacía.
   * Se crea una vez y se conserva entre repintados.
   */
  function crearBuscador(alCambiar) {
    var caja = el('label', 'busca');
    caja.innerHTML = ICONOS.search;
    var input = el('input');
    input.type = 'search';
    input.placeholder = T.catSearch;
    input.setAttribute('aria-label', T.catSearch);
    input.maxLength = 80;
    input.autocomplete = 'off';
    input.spellcheck = false;
    // Al empezar a buscar ya están los productos de todas las categorías.
    input.addEventListener('focus', cargarTodos);
    input.addEventListener('input', function () { alCambiar(input.value); });
    input.addEventListener('keydown', function (e) {
      if (e.key !== 'Escape' || !input.value) return;
      e.preventDefault();
      e.stopPropagation();
      input.value = '';
      alCambiar('');
    });
    caja.appendChild(input);
    return { caja: caja, input: input };
  }

  /** Las palabras del buscador: desde 2 letras (escribe y ya filtra), sin las vacías. */
  function terminosBusca(t) {
    var vistos = {};
    return palabras(t).filter(function (w) { if (w.length < 2 || VACIAS[w] || vistos[w]) return false; vistos[w] = true; return true; });
  }

  /** Lo que coincide con el buscador en todas las categorías (o por qué no hay nada). */
  function resultados(texto, accion) {
    var lista = el('div', 'prods');
    var hallados = buscar(terminosBusca(texto), productosCargados());
    hallados.forEach(function (x) { lista.appendChild(tarjeta(x.p, function () { accion(x.p); })); });
    if (hallados.length) return lista;
    var faltan = (config.categories || []).some(function (c) { return !productos[c.id] && !fallos[c.id]; });
    if (faltan) cargarTodos();
    lista.appendChild(el('p', 'hint', faltan ? T.loadingProducts : f(T.catNone, { q: texto.trim() })));
    return lista;
  }

  /** La categoría de un producto ya cargado (para recordarla al elegirlo desde el buscador). */
  function categoriaDe(p) {
    var cats = config.categories || [];
    for (var i = 0; i < cats.length; i++) {
      var ps = productos[cats[i].id] || [];
      for (var j = 0; j < ps.length; j++) if (ps[j].id === p.id) return cats[i].id;
    }
    return local.cat;
  }

  /** Los productos ya cargados de todas las categorías del planificador, sin repetir. */
  function productosCargados() {
    var out = [], vistos = {};
    (config.categories || []).forEach(function (c) {
      (productos[c.id] || []).forEach(function (p) { if (!vistos[p.id]) { vistos[p.id] = true; out.push(p); } });
    });
    return out;
  }

  /** Una vez por página: los productos de todas las categorías, para buscar mientras escribe. */
  function cargarTodos() {
    if (todosPedidos) return;
    todosPedidos = true;
    (config.categories || []).forEach(function (c) { if (!productos[c.id] && !fallos[c.id]) cargarProductos(c.id); });
  }

  /**
   * Las palabras de la búsqueda que encontraron algo en estos resultados: el
   * título del catálogo dice «deck madera terraza», no todo el mensaje («Hola,
   * un deck de madera para la terraza de 20 metros, unos 30 mil quetzales»).
   */
  function usadosEn(hallados) {
    var vistos = {}, out = [];
    hallados.forEach(function (x) {
      (x.usados || []).forEach(function (t) { if (!vistos[t]) { vistos[t] = true; out.push(t); } });
    });
    return out;
  }

  /** Las palabras del texto que dijo el visitante (con sus tildes) que son de la búsqueda. */
  function enSusPalabras(texto, ts) {
    var quedan = {};
    ts.forEach(function (t) { quedan[t] = true; });
    return String(texto).split(/[^0-9A-Za-zÀ-ÖØ-öø-ÿ]+/).filter(function (w) {
      var n = normalizar(w);
      if (!quedan[n]) return false;
      delete quedan[n];
      return true;
    }).join(' ');
  }

  /**
   * El mensaje que envió: abre el catálogo si dice una de las frases de la
   * consola («opciones», «qué tienen»…), filtrado por lo demás que escribió
   * (o completo si nada coincide); o, si aún no eligió producto, cuando nombra
   * uno o una categoría. null: no lo abre.
   */
  function analizar(texto) {
    var dicho = ' ' + palabras(texto).join(' ') + ' ';
    if (dicho.trim().length < 3) return null;
    var pide = false, fuera = {};
    (config.catalogWords || []).forEach(function (fr) {
      var n = palabras(fr).join(' ');
      if (n && dicho.indexOf(' ' + n + ' ') >= 0) { pide = true; n.split(' ').forEach(function (w) { fuera[w] = true; }); }
    });
    var ts = terminos(texto).filter(function (t) { return !fuera[t]; });
    var hallados = buscar(ts, productosCargados());
    if (pide) {
      return hallados.length ? { q: enSusPalabras(texto, usadosEn(hallados)), productos: hallados.map(function (x) { return x.p; }) } : { q: null, productos: null };
    }
    // Ya eligió: nombrar un producto no es pedir el catálogo.
    if (estado && estado.projectType) return null;
    var fuertes = hallados.filter(function (x) { return x.fuerte; });
    return fuertes.length ? { q: enSusPalabras(texto, usadosEn(fuertes)), productos: fuertes.map(function (x) { return x.p; }) } : null;
  }

  /**
   * Qué catálogo se ve: el que abrió el último mensaje (por lo que dijo o porque
   * Tino lo puso) y, si no hay, el que sacó a mano.
   * {de, q, productos (null = recorrer por categorías), cat, clave}.
   */
  function catalogoAMostrar() {
    if (!catalogoEnChat() || !estado) return null;
    var m = null;
    if (local.catalogo) {
      var c = local.catalogo;
      m = { de: 'tino', q: c.query || null, productos: c.products && c.products.length ? c.products : null, cat: c.category || null };
    } else if (abiertoAMano()) m = { de: 'mano', q: null, productos: null, cat: null };
    if (!m) return null;
    m.clave = m.de + ':' + (m.q || '*') + ':' + (m.cat || '');
    if (m.clave === todoDe) m.productos = null;
    return m;
  }

  /** La categoría que se recorre en el catálogo del chat: la que eligió ahí, la que dijo Tino o la primera. */
  function categoriaVivo(m) {
    var cats = config.categories || [];
    var id = local.catVivo != null ? local.catVivo : m.cat;
    for (var i = 0; i < cats.length; i++) if (cats[i].id === id) return cats[i];
    return cats[0] || null;
  }

  function pintarCatalogoVivo() {
    if (!ui.cajon) return;
    var m = catalogoAMostrar();
    ui.body.classList.toggle('con-cajon', !!m);
    ui.cajon.classList.toggle('on', !!m);
    ui.cajon.inert = !m;
    ui.tira.hidden = !m;
    ui.asa.hidden = !!m || !catalogoEnChat();
    if (!m) ui.buscaVivo.input.value = '';
    if (ui.asa.hidden) ui.asa.classList.remove('asoma');
    // Cerrado, el cajón conserva lo que tenía mientras sale de la pantalla.
    if (!m) return;
    [ui.cajon, ui.tira].forEach(function (destino) { llenarCatalogo(destino, m); });
  }

  function llenarCatalogo(destino, m) {
    // El buscador (solo en el cajón) no se quita: perdería el foco mientras escribe.
    var busca = destino === ui.cajon ? ui.buscaVivo : null;
    [].slice.call(destino.childNodes).forEach(function (n) { if (!busca || n !== busca.caja) destino.removeChild(n); });
    var texto = busca ? busca.input.value : '';
    var buscando = terminosBusca(texto).length > 0;
    var cab = el('div', 'vcab');
    cab.appendChild(el('span', 'lbl', T.catTitle));
    if (!buscando && m.productos && m.q) cab.appendChild(el('span', 'vq', '«' + m.q + '»'));
    if (!buscando && m.productos) cab.appendChild(boton('link', T.catAll, function () { todoDe = m.clave; pintarCatalogoVivo(); }));
    var x = boton('x', '×', cerrarCatalogoVivo);
    x.setAttribute('aria-label', T.catClose);
    x.title = T.catClose;
    cab.appendChild(x);
    destino.insertBefore(cab, destino.firstChild);
    if (busca && busca.caja.parentNode !== destino) destino.appendChild(busca.caja);
    if (buscando) { destino.appendChild(resultados(texto, elegirDelChat)); return; }
    var lista = el('div', 'prods');
    if (m.productos) {
      m.productos.forEach(function (p) { lista.appendChild(tarjeta(p, function () { elegirDelChat(p); })); });
      destino.appendChild(lista);
      return;
    }
    // Sin filtro: por categorías, como en el catálogo de la izquierda.
    var caja = el('div', 'vtipos');
    var cats = config.categories || [];
    var actual = categoriaVivo(m);
    if (cats.length > 1) {
      var fila = el('div', 'chips');
      cats.forEach(function (c) {
        var b = botonLibre('chip' + (c.id === actual.id ? ' on' : ''), c.name, function () { local.catVivo = c.id; guardar(); pintarCatalogoVivo(); });
        b.setAttribute('aria-pressed', c.id === actual.id ? 'true' : 'false');
        fila.appendChild(b);
      });
      caja.appendChild(fila);
    }
    var ps = productos[actual.id];
    if (!ps && fallos[actual.id]) {
      lista.appendChild(el('p', 'hint', fallos[actual.id]));
      lista.appendChild(boton('rbtn', T.retry, function () { fallos[actual.id] = null; cargarProductos(actual.id); pintar(); }));
    } else if (!ps) {
      cargarProductos(actual.id);
      lista.appendChild(el('p', 'hint', T.loadingProducts));
    } else if (!ps.length) {
      lista.appendChild(el('p', 'hint', T.noProducts));
    }
    (ps || []).forEach(function (p) { lista.appendChild(tarjeta(p, function () { elegirDelChat(p); })); });
    caja.appendChild(lista);
    destino.appendChild(caja);
  }

  /** Distancia al borde izquierdo (px) a la que asoma la pestaña del catálogo. */
  var ZONA_ASA = 64;

  /** El cursor cerca del borde izquierdo: asoma la pestaña para sacar el catálogo. */
  function asomar(e) {
    if (e.pointerType && e.pointerType !== 'mouse') return;
    if (ui.asa.hidden) return;
    var r = ui.body.getBoundingClientRect();
    ui.asa.classList.toggle('asoma', e.clientX - r.left < ZONA_ASA || ui.asa.contains(e.target));
  }

  /** Tocó la pestaña: el catálogo completo, por categorías, hasta que lo cierre o elija. */
  function abrirCatalogoVivo() {
    if (!catalogoEnChat()) return;
    local.catAbierto = true;
    guardar();
    cargarTodos();
    pintarCatalogoVivo();
    var x = ui.cajon.querySelector('.x');
    if (x) x.focus();
  }

  /** × (o Esc): se cierra lo que se ve, hasta que otro mensaje (o la pestaña) lo vuelva a abrir. */
  function cerrarCatalogoVivo() {
    local.catalogo = null;
    local.catAbierto = false;
    guardar();
    pintarCatalogoVivo();
    if (ui.input && !ui.input.disabled) ui.input.focus();
  }

  /**
   * Tocó un producto del catálogo del chat: queda elegido y se lo cuenta a Tino
   * («Me interesa: …»), que sigue la conversación desde ahí. Si ya era el
   * elegido, vuelve a su foto original.
   */
  function elegirDelChat(p) {
    local.catalogo = null;
    local.catAbierto = false;
    // Con el precio: en el chat la lista no se carga al recargar la página (al cargarla, manda la de la lista).
    local.prod = resumen(p);
    guardar();
    var decir = f(T.pickMsg, { p: p.name });
    if (estado.projectType === p.type) { if (!volverAlOriginal(p)) enviar(decir); return; }
    ocupar(true);
    pedir('POST', ruta('/update'), { projectType: p.type }).then(function (res) {
      if (!res.ok) { aplicar(res, function () {}); return; }
      estado = res.data;
      ocupado = false;
      enviar(decir);
    });
  }

  /**
   * Las medidas del producto elegido: largo × fondo si se vende por m² (el
   * servidor calcula el área), o cuántos si se vende por unidad. Con una
   * opción suya en pantalla, «Probar estas medidas» crea otra desde ella.
   */
  function pintarMedidas() {
    if (!ui.medir) return;
    ui.medir.textContent = '';
    ui.medir.className = '';
    var p = productoElegido();
    if (!p) return;
    var o = activa();
    var desde = o && o.projectType === p.type ? o.letter : null;
    var previas = local.medidas && local.medidas.type === p.type ? local.medidas : {};
    var area = porArea(p.unit);
    var form = el('form', 'medir');
    form.appendChild(el('span', 'lbl', area ? T.measures : T.qty));
    function campo(texto, valor) {
      // Sin texto (la cantidad): el título de la sección ya lo dice; queda como nombre accesible.
      var l = el('label', null, area ? texto : null);
      var i = el('input');
      if (!area) i.setAttribute('aria-label', texto);
      i.type = 'number'; i.inputMode = 'decimal'; i.min = '0'; i.step = 'any';
      if (valor != null) i.value = valor;
      l.appendChild(i);
      form.appendChild(l);
      return i;
    }
    var largo = area ? campo(T.length, previas.ancho) : null;
    var fondo = area ? campo(T.depth, previas.profundidad) : null;
    var cuantos = area ? null : campo(T.qty, previas.quantity != null ? previas.quantity : 1);
    var nota = area ? el('span', 'area') : null;
    function n(i) { var v = Number(String(i.value).replace(',', '.')); return v > 0 ? v : null; }
    function calcular() {
      if (!nota) return;
      var a = n(largo), b = n(fondo);
      nota.textContent = a && b ? f(T.areaIs, { a: Math.round(a * b * 100) / 100 }) : '';
    }
    if (area) {
      largo.addEventListener('input', calcular);
      fondo.addEventListener('input', calcular);
      form.appendChild(nota);
      calcular();
    }
    var b = el('button', null, desde ? (area ? T.rebuild : T.rebuildQty) : T.build);
    b.type = 'submit';
    b.disabled = ocupado;
    form.appendChild(b);
    form.addEventListener('submit', function (e) {
      e.preventDefault();
      if (ocupado) return;
      var cuerpo = { projectType: p.type };
      if (desde) cuerpo.from = desde;
      if (area) {
        var a = n(largo), c = n(fondo);
        if (!a || !c) { aviso = T.badNumber; pintar(); return; }
        cuerpo.params = { ancho: a, profundidad: c };
        local.medidas = { type: p.type, ancho: a, profundidad: c };
      } else {
        var q = n(cuantos);
        if (!q) { aviso = T.badNumber; pintar(); return; }
        cuerpo.quantity = q;
        local.medidas = { type: p.type, quantity: q };
      }
      aviso = null;
      guardar();
      crearOpcion(cuerpo);
    });
    ui.medir.appendChild(form);
  }



  function pintarConversacion() {
    ui.log.textContent = '';
    var mensajes = local.messages || [];
    if (!mensajes.length) {
      // Empezó desde una imagen: el saludo ya cuenta con la foto.
      var cuantos = vistos().length, suyo = productoElegido();
      var saludo = !config.chat ? T.noChat : local.mode === 'image' && estado.photo ? T.helloImage
        : !comparando() ? T.hello : !cuantos ? T.cmpHelloNone
        : !suyo ? T.hello : f(cuantos > 1 ? T.cmpHello : T.cmpHelloOne, { n: cuantos, p: suyo.name });
      ui.log.appendChild(el('div', 'msg bot', saludo));
    }
    mensajes.forEach(function (m, i) {
      var burbuja = el('div', 'msg ' + (m.from === 'me' ? 'me' : m.from === 'err' ? 'err' : 'bot'), m.text);
      // Las respuestas rápidas van dentro del último mensaje del asistente.
      if (i === mensajes.length - 1 && m.from === 'bot' && (local.replies || []).length) {
        var fila = el('div', 'replies');
        local.replies.forEach(function (r) {
          var b = boton('reply', r.label, function () { responder(r); });
          b.disabled = ocupado;
          fila.appendChild(b);
        });
        burbuja.appendChild(fila);
      }
      ui.log.appendChild(burbuja);
    });
    if (escribiendo) {
      // Tino pensando mientras responde. Con render en pantallas amplias flota sobre el escenario y aquí quedan los tres puntos (CSS).
      var esc = el('div', 'typing');
      esc.setAttribute('role', 'status');
      esc.setAttribute('aria-label', T.typing);
      var mini = el('span', 'tino');
      mini.innerHTML = tino(ui.color, 'esc');
      esc.appendChild(mini);
      var pens = nube();
      pens.texto.textContent = espera.frase;
      ui.pensandoChat = pens.texto;
      esc.appendChild(pens.caja);
      var puntos = el('span', 'dots');
      for (var k = 0; k < 3; k++) puntos.appendChild(el('i'));
      esc.appendChild(puntos);
      ui.log.appendChild(esc);
    }
    if (aviso) ui.log.appendChild(el('div', 'msg err', aviso));
    if (ui.input) {
      // Eligió un producto de la lista y aún no hay propuesta: que diga sus medidas (o cuántos) en el chat.
      var elegido = productoElegido();
      ui.input.placeholder = activa() ? T.placeholder
        : elegido ? (porArea(elegido.unit) ? T.placeholderMeasures : T.placeholderReply) : T.placeholderFirst;
      ui.input.disabled = ocupado;
      ui.send.disabled = ocupado;
    }
  }

  /** El desvanecido de arriba solo cuando hay mensajes ocultos por encima. */
  var alFinal = true;
  function desvanecer() {
    ui.log.classList.toggle('fade', ui.log.scrollTop > 4);
    alFinal = ui.log.scrollHeight - ui.log.scrollTop - ui.log.clientHeight < 8;
  }
  function seguirAlFinal() {
    if (alFinal) ui.log.scrollTop = ui.log.scrollHeight;
    desvanecer();
  }

  /** Cambios de un toque, ya valorados: ajustan la propuesta (por dentro es una versión nueva). */
  function pintarCambios() {
    ui.alts.textContent = '';
    var o = activa();
    if (!o) {
      if (!config.chat && estado.projectType && !productoElegido()) ui.alts.appendChild(boton('first', T.firstOption, function () { crearOpcion({}); }));
      return;
    }
    // Se pasa del presupuesto: el cambio real que lo devuelve (o lo acerca), primero.
    var s = o.suggestion;
    if (o.budget && o.budget.status === 'over' && s && estado.budget != null) {
      var sug = boton('chip sug', f(s.fits ? T.backChip : T.closerChip, { c: s.label, t: dinero(s.total) }), function () {
        crearOpcion({ from: o.letter, choices: s.change });
      });
      sug.disabled = ocupado;
      ui.alts.appendChild(sug);
    }
    (o.alternatives || []).forEach(function (a) {
      var b = boton('chip', a.label, function () { crearOpcion({ from: o.letter, choices: a.change }); });
      b.title = dinero(a.total);
      b.disabled = ocupado;
      ui.alts.appendChild(b);
    });
  }







  // ── acciones ────────────────────────────────────────────────────────────
  function ocupar(si) {
    ocupado = si;
    if (!si && presupuestoPendiente != null) {
      var n = presupuestoPendiente;
      presupuestoPendiente = null;
      if (guardarPresupuesto(String(n))) return;
    }
    if (!si && marcasPorContar) {
      var texto = marcasPorContar;
      marcasPorContar = null;
      enviar(texto);
      return;
    }
    pintar();
  }

  function aplicar(res, siOk) {
    if (res.ok) {
      aviso = null;
      siOk(res.data);
    } else if (res.status === 404 && res.data && res.data.code === 'SESSION') {
      // El diseño venció: se empieza uno nuevo sin perder lo que escribió.
      local.session = null;
      guardar();
      return sesionNueva();
    } else {
      aviso = motivo(res);
    }
    ocupar(false);
  }

  /** Guarda el presupuesto escrito; true si salió la petición. */
  function guardarPresupuesto(valor) {
    var n = montoDe(valor != null ? valor : ui.budget.value);
    if (!n || (estado.budget != null && Number(estado.budget) === n)) { pintarPresupuesto(); return false; }
    // Con algo en curso (Tino, otra opción), se guarda al terminar: dos respuestas
    // en carrera dejarían en pantalla la que llegue última, quizá sin el monto nuevo.
    if (ocupado) { presupuestoPendiente = n; pintarPresupuesto(); return false; }
    ocupar(true);
    pedir('POST', ruta('/update'), { budget: n }).then(function (res) { aplicar(res, function (d) { estado = d; }); });
    return true;
  }

  function elegirTipo(code) {
    if (estado.projectType === code) return;
    ocupar(true);
    pedir('POST', ruta('/update'), { projectType: code }).then(function (res) { aplicar(res, function (d) { estado = d; }); });
  }





  /** Una opción nueva sin pasar por el asistente (chips, sugerencia): se cuenta en el chat. */
  function crearOpcion(cuerpo) {
    ocupar(true);
    local.replies = [];
    pedir('POST', ruta('/options'), cuerpo).then(function (res) {
      aplicar(res, function (d) {
        estado = d.state;
        var o = activa();
        if (o) {
          local.messages.push({ from: 'bot', text: o.total != null
            ? f(T.created, { t: dinero(o.total), s: textoEstado(o) })
            : T.createdReview });
          guardar();
        }
      });
    });
  }

  function responder(r) {
    if (r.change && activa()) crearOpcion({ from: activa().letter, choices: r.change });
    else if (r.change) crearOpcion({ choices: r.change });
    else enviar(r.text || r.label);
  }

  function enviar(texto) {
    if (!config.chat) return;
    var valor = (texto != null ? texto : ui.input.value).trim();
    if (!valor || ocupado) return;
    if (texto == null) { ui.input.value = ''; ui.input.style.height = 'auto'; }
    local.messages.push({ from: 'me', text: valor });
    local.replies = [];
    // Un mensaje escrito: lo que pidió ver completo ya no aplica y, si pregunta por
    // las opciones (o nombra un producto antes de elegir uno), el catálogo se abre
    // ya, filtrado, sin esperar a Tino. Con un botón o al elegir un producto, no.
    var abrio = null;
    if (texto == null) {
      todoDe = null;
      local.catVivo = null;
      var a = catalogoEnChat() && config.chatCatalog ? analizar(valor) : null;
      if (a) local.catalogo = abrio = { query: a.q, category: null, products: a.productos || [] };
    }
    guardar();
    escribiendo = true;
    ocupar(true);
    pedir('POST', ruta('/messages'), { id: rid(22), text: valor }).then(function (res) {
      escribiendo = false;
      aplicar(res, function (d) {
        (d.messages || []).forEach(function (m) { local.messages.push({ from: 'bot', text: m }); });
        local.replies = d.replies || [];
        // Lo que Tino puso en pantalla en este turno manda; si no puso nada, queda el
        // que abrió el mensaje o, si el mensaje no abrió ninguno, se cierra el que hubiera.
        local.catalogo = catalogoEnChat() ? d.catalog || abrio : null;
        estado = d.state;
        guardar();
      });
      if (ui.input && !ocupado) ui.input.focus();
    });
  }

  function pedirRender(letra) {
    // El render sale en su espacio: se ve esa foto mientras llega, no la del catálogo.
    local.viendo = null;
    guardar();
    pidiendoRender = true;
    ocupar(true);
    pedir('POST', ruta('/options/' + encodeURIComponent(letra) + '/render')).then(function (res) {
      pidiendoRender = false;
      consultaHasta = 0;
      aplicar(res, function (d) { estado = d; });
    });
  }

  /** Si lo que arrastra es un archivo suyo. Las imágenes de una página el navegador también las da como archivo: las de esta traen su marca. */
  function traeArchivo(e) {
    var tipos = Array.prototype.slice.call((e.dataTransfer && e.dataTransfer.types) || []);
    return tipos.indexOf('Files') >= 0 && tipos.indexOf(DE_LA_PAGINA) < 0;
  }

  /**
   * Arrastrar una imagen al planificador: mientras pasa por encima, el escenario
   * se vuelve la zona donde soltarla; al soltar, se sube como la foto del diseño
   * (la misma que el botón de imagen). El navegador avisa sin parar mientras
   * arrastra (dragover): cuando deja de avisar, la zona se quita sola. No se
   * cuentan entradas y salidas, porque si algo se vuelve a dibujar a medio
   * arrastre la cuenta no cierra y la zona se quedaría tapando el diseño.
   */
  function prepararArrastre() {
    var reloj = null;
    function sePuede() { return !!(local.mode && estado && !ocupado); }
    function apagar() { clearTimeout(reloj); ui.center.classList.remove('arrastrando'); }
    function encima(e) {
      // Si ya la atendió la zona del paso de la imagen, es de ella.
      if (e.defaultPrevented || !traeArchivo(e)) return;
      // Siempre se atiende: si no, al soltarla el navegador abriría el archivo y se iría de la página.
      e.preventDefault();
      if (!sePuede()) { e.dataTransfer.dropEffect = 'none'; apagar(); return; }
      e.dataTransfer.dropEffect = 'copy';
      ui.center.classList.add('arrastrando');
      clearTimeout(reloj);
      reloj = setTimeout(apagar, 900);
    }
    ui.body.addEventListener('dragenter', encima);
    ui.body.addEventListener('dragover', encima);
    ui.body.addEventListener('dragleave', function (e) {
      // Al pasar de un elemento a otro también avisa: solo cuenta si salió del planificador.
      var c = ui.body.getBoundingClientRect();
      if (e.clientX <= c.left || e.clientX >= c.right || e.clientY <= c.top || e.clientY >= c.bottom) apagar();
    });
    ui.body.addEventListener('drop', function (e) {
      apagar();
      if (e.defaultPrevented || !traeArchivo(e)) return;
      e.preventDefault();
      var archivo = e.dataTransfer.files && e.dataTransfer.files[0];
      if (archivo && sePuede()) subirFoto(archivo);
    });
  }

  function subirFoto(archivo) {
    // Cualquier imagen que el navegador abra: se convierte a JPG antes de subirla.
    if (!/^image\//.test(archivo.type || '')) { aviso = T.photoType; pintar(); return; }
    ocupar(true);
    comprimir(archivo).then(function (data) {
      return pedir('POST', ruta('/photo'), { data: data, name: archivo.name });
    }, function () {
      return { ok: false, status: 0, data: { message: T.photoErr } };
    }).then(function (res) { aplicar(res, function (d) { estado = d; local.viendo = null; guardar(); }); });
  }

  function quitarFoto() {
    ocupar(true);
    pedir('POST', ruta('/update'), { removePhoto: true }).then(function (res) { aplicar(res, function (d) { estado = d; }); });
  }

  /** La foto se reduce en el navegador (lado mayor 1600 px, JPG): sube rápido y pesa poco. */
  function comprimir(archivo) {
    return new Promise(function (ok, mal) {
      var u = URL.createObjectURL(archivo);
      var img = new Image();
      img.onload = function () {
        URL.revokeObjectURL(u);
        var k = Math.min(1, MAX_LADO / Math.max(img.width, img.height));
        var c = document.createElement('canvas');
        c.width = Math.round(img.width * k);
        c.height = Math.round(img.height * k);
        var ctx = c.getContext('2d');
        ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, c.width, c.height);
        ctx.drawImage(img, 0, 0, c.width, c.height);
        var data = c.toDataURL('image/jpeg', CALIDAD);
        ok(data.slice(data.indexOf(',') + 1));
      };
      img.onerror = function () { URL.revokeObjectURL(u); mal(new Error('foto')); };
      img.src = u;
    });
  }

  /** «Empezar de nuevo»: sin preguntar si no hay nada que perder; si hay propuesta, conversación o foto, se confirma. */
  function reiniciar() {
    var hayAlgo = estado && ((estado.options || []).length || (local.messages || []).length || estado.photo);
    if (!hayAlgo) { empezarDeNuevo(); return; }
    confirmar(T.resetTitle, T.resetBody, T.reset, empezarDeNuevo);
  }

  /**
   * Una confirmación dentro del planificador, con su estilo. Esc, Cancelar o tocar
   * fuera la cierran. `opc`: su icono y el botón que la abrió (al cancelar recupera el foco).
   */
  function confirmar(titulo, texto, si, alAceptar, opc) {
    cerrarDialogo(false);
    var capa = el('div', 'dlg');
    var tarjeta = el('div', 'dlg-card');
    tarjeta.setAttribute('role', 'alertdialog');
    tarjeta.setAttribute('aria-modal', 'true');
    var ic = el('span', 'ic');
    ic.innerHTML = (opc && opc.icono) || ICONOS.reiniciar;
    tarjeta.appendChild(ic);
    var t = el('b', null, titulo);
    t.id = 'pl-dlg-t';
    tarjeta.setAttribute('aria-labelledby', t.id);
    tarjeta.appendChild(t);
    tarjeta.appendChild(el('p', null, texto));
    var acciones = el('div', 'dlg-btns');
    var no = boton('ghost', T.cancel, function () { cerrarDialogo(true); });
    var ok = boton('primary', si, function () { cerrarDialogo(false); alAceptar(); });
    acciones.appendChild(no);
    acciones.appendChild(ok);
    tarjeta.appendChild(acciones);
    capa.appendChild(tarjeta);
    capa.addEventListener('click', function (e) { if (e.target === capa) cerrarDialogo(true); });
    capa.addEventListener('keydown', function (e) {
      if (e.key === 'Escape') { e.preventDefault(); cerrarDialogo(true); }
    });
    ui.pl.appendChild(capa);
    ui.dialogo = capa;
    ui.dialogoDe = (opc && opc.origen) || ui.reset;
    no.focus();
  }

  function cerrarDialogo(devolverFoco) {
    if (!ui.dialogo) return;
    ui.dialogo.remove();
    ui.dialogo = null;
    if (devolverFoco && ui.dialogoDe) ui.dialogoDe.focus();
  }

  function empezarDeNuevo() {
    local = { session: null, messages: [], replies: [] };
    todoDe = null;
    vitrina.cat = vitrina.error = null;
    vitrina.marcados = [];
    vitrina.agregando = vitrina.tope = pasoCatalogo = false;
    if (ui.buscaVit) ui.buscaVit.input.value = '';
    aviso = null;
    estado = null;
    if (consulta) { clearTimeout(consulta); consulta = null; }
    consultaHasta = 0;
    acompanar();
    ui.log.textContent = '';
    // Con una sola forma de planificar no hay nada que elegir: diseño nuevo directo.
    if (modos().length < 2) local.mode = 'catalog';
    guardar();
    mostrar();
    if (local.mode) sesionNueva();
  }

  // ── sesión ──────────────────────────────────────────────────────────────
  function sesionNueva() {
    marcasPorContar = null;
    ocupar(true);
    return pedir('POST', '/sessions', {}).then(function (res) {
      if (res.ok) {
        local.session = res.data.session;
        estado = res.data;
        guardar();
      } else {
        aviso = motivo(res);
      }
      ocupado = false;
      if (estado) { pintar(); retomarElegido(); } else pintarError();
    });
  }

  function pintarError() {
    ui.log.textContent = '';
    ui.log.appendChild(el('div', 'msg err', aviso || T.error));
  }

  function cargarSesion() {
    if (!local.session) return sesionNueva();
    return pedir('GET', ruta()).then(function (res) {
      if (res.ok) {
        estado = res.data;
        pintar();
        retomarElegido();
      } else if (res.status === 404) {
        // El diseño venció: uno nuevo, con la misma forma de planificar que había elegido.
        local = { session: null, messages: [], replies: [], mode: local.mode };
        sesionNueva();
      } else {
        aviso = motivo(res);
        pintarError();
      }
    });
  }

  // ── arranque ────────────────────────────────────────────────────────────
  function iniciar() {
    pedir('GET', '/config').then(function (res) {
      if (!res.ok) {
        console.warn('[Stackline] El planificador no se muestra: ' + ((res.data && res.data.message) || 'error'));
        return;
      }
      config = res.data;
      montar();
      // Con una sola forma de planificar no hay nada que elegir.
      if (!local.mode && modos().length < 2) {
        local.mode = 'catalog';
        guardar();
      }
      if (local.mode || !local.session) {
        mostrar();
        if (local.mode) cargarSesion();
        return;
      }
      // Un diseño de antes de elegir cómo planificar: si ya tiene algo (propuesta o
      // conversación) sigue como se veía, con catálogo; vacío, se elige cómo planificar.
      pedir('GET', ruta()).then(function (r2) {
        if (!r2.ok && r2.status !== 404) {
          // Sin poder saberlo (red, servidor), no se descarta: sigue con catálogo.
          local.mode = 'catalog';
          guardar();
          mostrar();
          aviso = motivo(r2);
          pintarError();
          return;
        }
        var conAlgo = r2.ok && ((r2.data.options || []).length > 0 || (local.messages || []).length > 0);
        if (conAlgo) {
          estado = r2.data;
          local.mode = 'catalog';
        } else {
          local = { session: null, messages: [], replies: [] };
        }
        guardar();
        mostrar();
        if (conAlgo) pintar();
      });
    });
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', iniciar);
  else iniciar();
})();
