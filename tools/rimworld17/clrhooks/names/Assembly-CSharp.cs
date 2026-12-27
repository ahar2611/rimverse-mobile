// The few names of the game's own library that the hook derives from or sets directly, for the compiler only:
// build_clrhooks.sh makes a library of it to compile against, nothing of it goes into the app.
namespace Verse
{
    public abstract class UIMenuBackground { public abstract void BackgroundOnGUI(); }
    public static class UIMenuBackgroundManager { public static UIMenuBackground background; }
}
