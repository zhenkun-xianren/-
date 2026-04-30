#ifndef __LED_PWM_H__
#define __LED_PWM_H__

#include <stdint.h>
#include "main.h"

#define LED_TIMx          TIM2
#define LED_CCRx          TIM2->CCR2

#define LED_PWM_MAX_VALUE 100

void led_pwm_init(void);
void led_pwm_set(uint8_t value);
uint16_t led_pwm_get(void);

#endif // __LED_PWM_H__