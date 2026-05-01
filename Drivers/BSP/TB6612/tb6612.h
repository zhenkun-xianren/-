#ifndef __TB6612_H
#define __TB6612_H

#include <stdint.h>

#define TB6612A_PORT GPIOB
#define TB6612A_PIN_IN1 GPIO_PIN_15
#define TB6612A_PIN_IN2 GPIO_PIN_14


#define TB6612B_PORT GPIOB
#define TB6612B_PIN_IN1 GPIO_PIN_13
#define TB6612B_PIN_IN2 GPIO_PIN_12

#define TB6612A_TIM     TIM2
#define TB6612A_PIN_PWM GPIO_PIN_0
#define TB6612B_PIN_PWM GPIO_PIN_1
#define TB6612_PIN_PWM_PORT GPIOA

#define TB6612_PIN_STBY GPIO_PIN_3
#define TB6612_PIN_ENA GPIO_PIN_4
#define TB6612_PIN_ENB GPIO_PIN_5

enum{
    TB6612_DIR_LEFT_FORWARD,
    TB6612_DIR_RIGHT_FORWARD,
    TB6612_DIR_LEFT_BACKWARD,
    TB6612_DIR_RIGHT_BACKWARD,
    TB6612_DIR_LEFT_STOP,
    TB6612_DIR_RIGHT_STOP,
    TB6612_DIR_Default,
};



#define TB6612_CLOCK_ENABKE() do { \
                                RCC->APB2ENR |= RCC_APB2ENR_IOPBEN;; \
                                RCC->APB1ENR |= RCC_APB1ENR_TIM2EN; \
                                RCC->APB2ENR |= RCC_APB2ENR_IOPAEN; \
                            } while (0);
void tb6612_init(void);
void tb6612_set_speed(uint32_t left_speed , uint32_t right_speed);
void tb6612_set_direction(uint32_t left_direction,uint32_t right_direction);
uint8_t tb6612_get_speed(uint8_t dir);
#endif // __TB6612_H
