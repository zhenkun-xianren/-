#include "servo.h"
#include "pwm.h"
#include "delay.h"

void servo_init(void)
{
    TIM2_PWM_Init(19999, 63);  // 50Hz, 20ms
}

void servo_set(uint16_t value)
{
    value = 499 + value * 20;
    TIM2->CCR1 = value;
}

void servo_test(void)
{
    uint16_t servo_value = 0;
    while (1)
    {
        servo_value = servo_value > 100 ? 0 : servo_value + 10;
        servo_set(servo_value);
        delay_ms(1000);
    }
}