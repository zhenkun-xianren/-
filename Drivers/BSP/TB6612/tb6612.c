#include "tb6612.h"
#include "system.h"

/**
 * @brief 初始化TB6612用到的GPIO
 * @param 1 void 
 * @return void
 */
static void tb6612_gpio_init(void)
{
    sys_gpio_set(TB6612A_PORT, TB6612A_PIN_IN1,SYS_GPIO_MODE_OUT,SYS_GPIO_OTYPE_PP,SYS_GPIO_SPEED_MID,0);
    sys_gpio_set(TB6612A_PORT, TB6612A_PIN_IN2,SYS_GPIO_MODE_OUT,SYS_GPIO_OTYPE_PP,SYS_GPIO_SPEED_MID,0);
    sys_gpio_set(TB6612B_PORT, TB6612B_PIN_IN1,SYS_GPIO_MODE_OUT,SYS_GPIO_OTYPE_PP,SYS_GPIO_SPEED_MID,0);
    sys_gpio_set(TB6612B_PORT, TB6612B_PIN_IN2,SYS_GPIO_MODE_OUT,SYS_GPIO_OTYPE_PP,SYS_GPIO_SPEED_MID,0);
    sys_gpio_set(TB6612_PIN_PWM_PORT, TB6612A_PIN_PWM ,SYS_GPIO_MODE_AF,SYS_GPIO_OTYPE_PP,SYS_GPIO_SPEED_MID,0);
    sys_gpio_set(TB6612_PIN_PWM_PORT, TB6612B_PIN_PWM ,SYS_GPIO_MODE_AF,SYS_GPIO_OTYPE_PP,SYS_GPIO_SPEED_MID,0);
}
/**
 * @brief 初始化TB6612用到的PWM 
 * 
 * @param 1 void
 * @return  void
 */
void tb6612_pwm_init(void)
{
    TB6612A_TIM->PSC = 63;
    TB6612A_TIM->ARR = 999;
    TB6612A_TIM->CCR1 = 0;
    TB6612A_TIM->CCR2 = 0;

    TB6612A_TIM->CCMR1 &= ~ TIM_CCMR1_OC1M_Msk;
    TB6612A_TIM->CCMR1 |= (TIM_CCMR1_OC1M_2|TIM_CCMR1_OC1M_1);//设置为PWM模式1
    TB6612A_TIM->CCMR1 |= TIM_CCMR1_OC1PE;//使能预装载
    TB6612A_TIM->CCMR1 &= ~TIM_CCMR1_CC1S_Msk;//设置为输出引脚
    
    TB6612A_TIM->CCMR1 &= ~ TIM_CCMR1_OC2M_Msk;
    TB6612A_TIM->CCMR1 |= (TIM_CCMR1_OC2M_2|TIM_CCMR1_OC2M_1);//设置为PWM模式1
    TB6612A_TIM->CCMR1 |= TIM_CCMR1_OC2PE;//使能预装载
    TB6612A_TIM->CCMR1 &= ~TIM_CCMR1_CC2S_Msk;//设置为输出引脚
    
    TB6612A_TIM->CCER |= TIM_CCER_CC1E;
    TB6612A_TIM->CCER |= TIM_CCER_CC2E;

    TB6612A_TIM->CR1 |= TIM_CR1_CEN;
}

/**
 * @brief 设置TB6612的PWM速度
 * 
 * @param dir 方向 0为左轮 1为右轮
 * @return 返回的速度
 */
uint8_t tb6612_get_speed(uint8_t dir)
{
    if(dir == 0)
    {
        if(TB6612A_TIM->CCR1 == 0)return 0;
        return TB6612A_TIM->CCR1*100/TB6612A_TIM->ARR+1;
    }
    else
    {
        if(TB6612A_TIM->CCR2 == 0)return 0;
        return TB6612A_TIM->CCR2*100/TB6612A_TIM->ARR+1;
    }
}

/**
 * @brief 设置TB6612的PWM速度
 * 
 * @param left_speed 左轮速度
 * @param right_speed 右轮速度
 * @return void
 */
void tb6612_set_speed(uint32_t left_speed , uint32_t right_speed)
{
    if(left_speed > 100) left_speed = 100;
    if(right_speed > 100) right_speed = 100;
    TB6612A_TIM->CCR1 =  (TB6612A_TIM->ARR*left_speed/100);
    TB6612A_TIM->CCR2 = (TB6612A_TIM->ARR*right_speed/100);
}

/**
 * @brief 设置TB6612的方向
 * 
 * @param left_direction 左轮方向
 * @param right_direction 右轮方向
 * @return void
 */
void tb6612_set_direction(uint32_t left_direction,uint32_t right_direction)
{
    switch (left_direction)
    {
    case TB6612_DIR_LEFT_FORWARD:
        TB6612A_PORT->BSRR = (TB6612A_PIN_IN1<<16);
        TB6612A_PORT->BSRR = TB6612A_PIN_IN2;
        break;
    case TB6612_DIR_LEFT_BACKWARD:
        TB6612A_PORT->BSRR = TB6612A_PIN_IN1;
        TB6612A_PORT->BSRR = (TB6612A_PIN_IN2<<16);
        break;
    case TB6612_DIR_LEFT_STOP:
        TB6612A_PORT->BSRR = (TB6612A_PIN_IN1<<16);
        TB6612A_PORT->BSRR = (TB6612A_PIN_IN2<<16);
        break;
    default:
        break;
    }
    switch (right_direction)
    {
    case TB6612_DIR_RIGHT_FORWARD:
        TB6612B_PORT->BSRR = (TB6612B_PIN_IN1<<16);
        TB6612B_PORT->BSRR = TB6612B_PIN_IN2;
        break;
    case TB6612_DIR_RIGHT_BACKWARD:
        TB6612B_PORT->BSRR = TB6612B_PIN_IN1;
        TB6612B_PORT->BSRR = (TB6612B_PIN_IN2<<16);
        break;
    case TB6612_DIR_RIGHT_STOP:
        TB6612B_PORT->BSRR = (TB6612B_PIN_IN1<<16);
        TB6612B_PORT->BSRR = (TB6612B_PIN_IN2<<16);
        break;
    default:
        break;
    }
}


void tb6612_init(void)
{
    TB6612_CLOCK_ENABKE();   
    tb6612_pwm_init();
    tb6612_gpio_init();
}
