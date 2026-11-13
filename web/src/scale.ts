import { createContext, useContext } from "react";

/**
 * Current CSS zoom of the content area. Mouse positions from the browser are in screen
 * pixels; inside the zoomed area they must be divided by this to hit the right spot.
 */
export const ScaleContext = createContext(1);

export const useScale = () => useContext(ScaleContext);
