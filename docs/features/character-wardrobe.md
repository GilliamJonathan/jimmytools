# Character Wardrobe

Saved outfits (skins) for each of your characters. Pick one, and it is put on with `/skin` whenever you play that
character. It is **on by default**; turn it off under *Config → CharacterSelect → Enable Character Wardrobe*.

It only works on `lords.rawb.tv`.

## Opening a wardrobe

* **Right-click** a character in `/char`, either on the [custom character select](character-select.md) or the
  server's chest. The custom screen shows a *Right-Click to change wardrobe* hint under each character.
* Or run `/wardrobe` for the character you're playing, or `/wardrobe <name>` for any of them.

!!! note
    Typing `/wardrobe` opens this screen, not the server's own `/wardrobe` hat closet. The closet is still
    there as `/hat` or `/hats`.

Every skin a character is seen wearing, in `/char` or in game, is kept in their wardrobe automatically.

## In the wardrobe

Outfits line up along the bottom like the character select roster.

* **Hover** an outfit to show it on the stage. Drag the figure to turn it.
* **Click** an outfit to make it that character's outfit (marked **P2**). If you're playing them, it goes on straight away, hat and all, with the wardrobe left open.
* **Click the P2 outfit** again to play that character (`/char <name>`); it goes on once they've loaded.
* **Right-click** an outfit to paint it or change its hat (see below).
* ++f++ twice deletes the outfit shown.
* The **?** figure at the end adds an outfit from a PNG file or an image link. You can also drop a PNG anywhere on
  the screen. Right-click the **?** to paint a new outfit from scratch.
* *Save current look* (in the same panel) keeps the skin and hat you have on now as an outfit, handy after the
  server's own skin editor or a hat change. It only works for the character you're playing.

New pictures are uploaded to [MineSkin](https://mineskin.org) (unlisted) so the server can serve them. Without an
account, MineSkin allows about ten uploads a minute.

## Painting

A paint screen with the figure on the right and the flat skin layout on the left. You can paint on either.

| Key | Does |
|---|---|
| ++b++ / ++e++ / ++g++ / ++i++ | Pencil, eraser (outer layer only), fill (stays inside one face), colour picker |
| ++alt++ + click | Pick a colour, then go back to the tool you had |
| ++tab++ | Switch between the base and outer layer |
| ++o++ | Show or hide the outer layer (shown when the painter opens) |
| ++m++ | Mirror strokes to the other arm or leg (off when the painter opens) |
| ++h++ | Show or hide the hat |
| ++up++ / ++down++ | Change the outfit's hat |
| ++ctrl+z++ / ++ctrl+y++ | Undo / redo |
| ++ctrl+s++ | Save |
| Right-drag / middle-drag / wheel | Turn / move / zoom the figure |

*Save* replaces the outfit you opened, and *Save as new* adds a copy. Painted outfits are also kept as PNGs in
`config/jimmytools/wardrobe/paint/`.

## Hats

Each outfit can have a hat, or no hat, set in the painter; wearing another hat in game doesn't change it. When the outfit goes on (when the character loads,
or you choose it in the wardrobe), the mod opens the server's hat closet (`/hat`) and does the rest for you:

1. Clicks *Remove Hat*, or the outfit's hat (turning pages if needed).
2. Puts the hat into your hand, then left-clicks the air to wear it. It looks up for a moment if a block or a
   player is in the way.
3. Puts your held item and view back.

The wardrobe's figure wears each outfit's hat. To change it, open the painter (right-click the outfit) and use the *HAT* panel under the skin map: leave alone, no hat, then every hat you own. The first time, it opens `/hat` for a moment to see which hats you have; *Refresh hat list* reads it again after you get a new one. Opening `/hat` yourself also updates it.

Choose *Leave alone* to have an outfit never change your hat. Turn hats off altogether under *Config →
CharacterSelect → Hats Follow Outfits*.

## Files

Everything lives in `config/jimmytools/wardrobe/`. If you used the standalone *Character Wardrobe* mod, its
`config/lomwardrobe` folder is copied over the first time.
