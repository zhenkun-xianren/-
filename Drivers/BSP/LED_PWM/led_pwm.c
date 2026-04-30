#include "led_pwm.h"
#include "pwm.h"

void led_pwm_init(void)
{
    PWM_Init();
    led_pwm_set(0);
}
void led_pwm_set(uint8_t value)
{
    if(value > 100)value = 100;
    LED_CCRx = LED_TIMx->ARR*value/100;
}

uint16_t led_pwm_get(void)
{
    return (float)((float)LED_CCRx/LED_TIMx->ARR)*100+1;
}