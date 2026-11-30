package com.js8call.example.service

/**
 * What to tell the operator when the radio doesn't answer on a USB serial port picked by hand in
 * Settings. Some radios show two serial ports on one USB connection and answer CAT on only one
 * (Xiegu X6100/X6200: port 1). The app never switches a port picked by hand; it says what it knows.
 */
object RigPortHint {
    /**
     * [chosen]: the port picked in Settings; [portsOnChip]: how many serial ports that USB device
     * has; [answeredBefore]: the port Auto last found this radio on, if any. Null when the device has
     * a single port, so there is nothing to add to the usual error.
     */
    fun noAnswer(chosen: Int, portsOnChip: Int, answeredBefore: Int?): String? = when {
        portsOnChip < 2 -> null

        answeredBefore != null && answeredBefore != chosen ->
            "The radio didn't answer on port $chosen. Its USB connection has $portsOnChip serial ports, and it " +
                "answered on port $answeredBefore before: pick port $answeredBefore, or Auto, in Settings → Radio."

        else ->
            "The radio didn't answer on port $chosen. Its USB connection has $portsOnChip serial ports: " +
                "try another, or Auto (it tries each and remembers the one that answers), in Settings → Radio."
    }
}
