/* Runs before the first paint. Pages with scroll scenes get their tall layout only when the person has not
   asked for less motion; without this class every scene is an ordinary, finished section. */
if (window.matchMedia('(prefers-reduced-motion: no-preference)').matches) {
    document.documentElement.classList.add('motion');
}

/* The browser skips the cross-fade between pages when it cannot finish it, for example on a quick second click
   or a redirect. The page itself has loaded normally then, so the skipped effect is not an error. */
['pagereveal', 'pageswap'].forEach((moment) => window.addEventListener(moment, (event) => {
    const fade = event.viewTransition;
    if (fade) {
        [fade.ready, fade.finished, fade.updateCallbackDone].forEach((step) => step?.catch(() => {}));
    }
}));
