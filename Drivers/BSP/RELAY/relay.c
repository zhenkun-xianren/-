#include "relay.h"
#include "system.h"
#include "stdio.h"

Relay relays[RELAY_COUNT] = {
    {FanRelay_PORT, FanRelay_PIN, RELAY_OFF},
    {DumpRelay_PORT, DumpRelay_PIN, RELAY_OFF},
};

void relay_init(void)
{
    RELAYS_CLK_ENABLE();
    // sys_gpio_set(relays[0].port, relays[0].pin, SYS_GPIO_MODE_OUT, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_MID, 0);
    // relay_set(0, relays[0].state);
    
    // sys_gpio_set(relays[1].port, relays[1].pin, SYS_GPIO_MODE_OUT, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_MID, 0);
    // relay_set(1, relays[1].state);

    // sys_gpio_set(relays[2].port, relays[2].pin, SYS_GPIO_MODE_OUT, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_MID, 0);
    // relay_set(2, relays[2].state);
    // sys_gpio_set(relays[2].port, relays[2].pin, SYS_GPIO_MODE_OUT, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_MID, 0);
    for (uint8_t i = 0; i < RELAY_COUNT; i++)
    {
        sys_gpio_set(relays[i].port, relays[i].pin, SYS_GPIO_MODE_OUT, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_MID, 0);
        relay_set(i, relays[i].state);
    }
}

void relay_set(uint8_t relay, uint8_t state)
{
    if (relay < RELAY_COUNT)
    {
        sys_gpio_pin_set(relays[relay].port, relays[relay].pin, state);
        relays[relay].state = state;
    }
}
void relay_toggle(uint8_t relay)
{
    if (relay < RELAY_COUNT)
    {
        relay_set(relay, !relays[relay].state);
    }
}
uint8_t relay_get(uint8_t relay)
{
    if (relay < RELAY_COUNT)
    {
        return relays[relay].state;
    }
    return 0;
}