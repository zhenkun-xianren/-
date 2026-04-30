#include "nvic.h"
#include "system.h"


uint16_t man_flag = 0;

void SR501_IRQHandler(void)
{
    if(EXTI->PR & SR501_PIN)
    {
        EXTI->PR = SR501_PIN;   /* 清除中断标志位 */
        man_flag = 10000;
    }
}

/**
* @brief       外部中断初始化程序
* @param       无
* @retval      无
*/
void extix_init(void)
{
   sys_nvic_ex_config(SR501_PORT, SR501_PIN, SYS_GPIO_FTIR);   /* KEY0配置为下降沿触发中断 */
   sys_nvic_init( 10, 0, EXTI9_5_IRQn, 4); /* 抢占0，子优先级2，组2 */
}



